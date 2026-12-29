package com.umer.deskpilot;

import android.content.*;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.io.*;
import java.security.*;
import java.util.*;
import okhttp3.*;
import org.json.*;

final class BlinkDrop {
  record Pick(Uri uri, String name, String folder) {}

  static final int LIMIT = 500;
  static final List<Job> jobs = new java.util.concurrent.CopyOnWriteArrayList<>();

  static String safe(String name) throws IOException {
    if (name == null
        || name.trim().isEmpty()
        || name.length() > 180
        || name.trim().endsWith(".")
        || name.matches(".*[<>:\"/\\\\|?*\\p{Cntrl}].*")
        || name.contains("\n")
        || name.contains("\r")) throw new IOException("Unsupported name");
    return name.trim();
  }

  static String folder(String path) throws IOException {
    if (path.isEmpty()) return "";
    String[] names = path.split("/", -1);
    if (names.length > 12) throw new IOException("Folder is too deep");
    for (int i = 0; i < names.length; i++) names[i] = safe(names[i]);
    return String.join("/", names);
  }

  static Pick pick(ContentResolver resolver, Uri uri) throws IOException {
    if (uri == null || !"content".equals(uri.getScheme())) throw new IOException();
    String name = null;
    try (var cursor =
        resolver.query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
      if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
    }
    return new Pick(uri, safe(name == null ? "Shared file" : name), "");
  }

  static void tree(ContentResolver resolver, Uri uri, List<Pick> picks) throws IOException {
    String id = DocumentsContract.getTreeDocumentId(uri);
    var root = DocumentsContract.buildDocumentUriUsingTree(uri, id);
    walk(resolver, uri, id, pick(resolver, root).name(), picks, new HashSet<>());
  }

  static void walk(
      ContentResolver resolver,
      Uri tree,
      String id,
      String path,
      List<Pick> picks,
      Set<String> seen)
      throws IOException {
    if (!seen.add(id) || seen.size() > 1000) throw new IOException();
    folder(path);
    String[] fields = {
      DocumentsContract.Document.COLUMN_DOCUMENT_ID,
      DocumentsContract.Document.COLUMN_DISPLAY_NAME,
      DocumentsContract.Document.COLUMN_MIME_TYPE
    };
    try (var rows =
        resolver.query(
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, id),
            fields,
            null,
            null,
            null)) {
      if (rows == null) throw new IOException();
      while (rows.moveToNext()) {
        String sub = rows.getString(0), name = safe(rows.getString(1));
        if (DocumentsContract.Document.MIME_TYPE_DIR.equals(rows.getString(2)))
          walk(resolver, tree, sub, path + "/" + name, picks, seen);
        else {
          if (picks.size() >= LIMIT) throw new IOException();
          picks.add(new Pick(DocumentsContract.buildDocumentUriUsingTree(tree, sub), name, path));
        }
      }
    }
  }

  static String size(long bytes) {
    if (bytes < 1024) return bytes + " B";
    int unit = Math.min(4, (int) (Math.log(bytes) / Math.log(1024)));
    return String.format(
        Locale.getDefault(),
        "%.1f %s",
        bytes / Math.pow(1024, unit),
        new String[] {"B", "KB", "MB", "GB", "TB"}[unit]);
  }

  enum Stage {
    QUEUED,
    PREPARING,
    TRANSFERRING,
    VERIFYING,
    SAVING,
    PAUSED,
    FAILED,
    DONE,
    CANCELLED
  }

  static final class Job {
    final PilotClient api;
    final Uri source;
    final String name, folder, id;
    volatile String hash, problem = "";
    volatile long total, completed;
    volatile Stage stage = Stage.QUEUED;
    volatile boolean paused, cancelled;
    volatile File file;
    volatile Call active;

    Job(PilotClient host, Pick pick) {
      api = host;
      name = pick.name;
      folder = pick.folder;
      source = pick.uri;
      id = null;
    }

    Job(PilotClient host, JSONObject offer) throws Exception {
      api = host;
      name = safe(offer.getString("name"));
      folder = folder(offer.optString("folder"));
      id = offer.getString("id");
      source = null;
      total = offer.getLong("bytes");
      hash = offer.getString("sha256");
      if (total < 0 || !id.matches("[a-f0-9]{32}") || !hash.matches("[a-f0-9]{64}"))
        throw new IOException();
    }

    String label() {
      return (source != null ? "↑   " : "↓   ") + (folder.isEmpty() ? "" : folder + "/") + name;
    }

    boolean finished() {
      return stage == Stage.DONE || stage == Stage.CANCELLED;
    }

    String status() {
      return switch (stage) {
        case DONE -> "Verified   ·   " + size(total);
        case PAUSED -> "Paused   ·   " + size(completed);
        case TRANSFERRING -> size(completed) + "  /  " + size(total);
        case FAILED -> problem;
        default -> stage.name().charAt(0) + stage.name().substring(1).toLowerCase(Locale.ROOT);
      };
    }

    void stop(boolean cancel) {
      paused = true;
      cancelled |= cancel;
      Call current = active;
      if (current != null) current.cancel();
      if (stage == Stage.QUEUED || stage == Stage.PAUSED || stage == Stage.FAILED) {
        stage = cancelled ? Stage.CANCELLED : Stage.PAUSED;
        if (cancelled) discard();
      }
    }

    void discard() {
      if (file != null) file.delete();
    }

    void check() throws InterruptedIOException {
      if (api.closed || paused || cancelled || Thread.currentThread().isInterrupted())
        throw new InterruptedIOException();
    }

    void run(Context context) {
      try {
        check();
        stage = Stage.PREPARING;
        if (file == null || !file.exists()) {
          file = File.createTempFile("blink-", ".part", context.getCacheDir());
          if (source != null) hash = null;
        }
        if (source != null) upload(context);
        else receive(context);
        stage = Stage.DONE;
      } catch (Exception e) {
        if (cancelled || api.closed) stage = Stage.CANCELLED;
        else if (paused) stage = Stage.PAUSED;
        else {
          problem =
              e instanceof PilotClient.Failure
                  ? e.getMessage()
                  : e instanceof SecurityException
                      ? "File access expired. Pick the file again."
                      : "Check the connection, file and free space.";
          stage = Stage.FAILED;
        }
      } finally {
        active = null;
        if (finished() || cancelled) discard();
      }
    }

    void upload(Context context) throws Exception {
      if (hash == null) {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (InputStream in = context.getContentResolver().openInputStream(source);
            var out = new FileOutputStream(file)) {
          if (in == null) throw new IOException();
          byte[] buffer = new byte[131072];
          int n;
          while ((n = in.read(buffer)) != -1) {
            check();
            out.write(buffer, 0, n);
            sha.update(buffer, 0, n);
          }
        }
        total = file.length();
        hash = PilotClient.hex(sha.digest());
      }
      check();
      JSONObject cursor =
          api.post(
              "/uploads",
              PilotClient.object("name", name, "folder", folder, "bytes", total, "sha256", hash));
      stage = Stage.TRANSFERRING;
      try (var data = new RandomAccessFile(file, "r")) {
        byte[] buffer = new byte[api.onlineMode() ? 262144 : 1048576];
        completed = cursor.getLong("next");
        while (!cursor.getBoolean("done")) {
          check();
          String key = cursor.getString("id");
          if (!key.matches("[a-f0-9]{32}") || completed < 0 || completed >= total)
            throw new IOException();
          data.seek(completed);
          int length = (int) Math.min(buffer.length, total - completed);
          data.readFully(buffer, 0, length);
          active =
              api.http.newCall(
                  api.request("/uploads/" + key + "?offset=" + completed)
                      .post(RequestBody.create(buffer, PilotClient.BINARY, 0, length))
                      .build());
          cursor = PilotClient.read(active);
          long next = cursor.getLong("next");
          if (next <= completed || next > total) throw new IOException();
          completed = next;
        }
        if (completed != total) throw new IOException();
      }
    }

    void receive(Context context) throws Exception {
      completed = file.length();
      if (completed > total) {
        discard();
        throw new IOException();
      }
      if (completed < total) {
        stage = Stage.TRANSFERRING;
        var request = api.request("/files/" + id);
        if (completed > 0) request.header("Range", "bytes=" + completed + "-");
        active = api.http.newCall(request.build());
        try (Response response = PilotClient.checked(active)) {
          if (response.code() == 200) completed = 0;
          if (response.body().contentLength() != total - completed) throw new IOException();
          try (var out = new FileOutputStream(file, completed != 0)) {
            copy(response.body().byteStream(), out, true);
          }
        }
      }
      check();
      if (file.length() != total) throw new IOException();
      stage = Stage.VERIFYING;
      var sha = MessageDigest.getInstance("SHA-256");
      try (var in = new FileInputStream(file)) {
        byte[] buffer = new byte[131072];
        int n;
        while ((n = in.read(buffer)) != -1) {
          check();
          sha.update(buffer, 0, n);
        }
      }
      if (!PilotClient.hex(sha.digest()).equals(hash)) {
        discard();
        throw new IOException();
      }
      stage = Stage.SAVING;
      var resolver = context.getContentResolver();
      ContentValues values = new ContentValues();
      values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
      String mime =
          MimeTypeMap.getSingleton()
              .getMimeTypeFromExtension(
                  name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
      values.put(
          MediaStore.MediaColumns.MIME_TYPE, mime == null ? "application/octet-stream" : mime);
      values.put(
          MediaStore.MediaColumns.RELATIVE_PATH,
          Environment.DIRECTORY_DOWNLOADS + "/BlinkDrop/" + (folder.isEmpty() ? "" : folder + "/"));
      values.put(MediaStore.MediaColumns.IS_PENDING, 1);
      Uri target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
      if (target == null) throw new IOException();
      try {
        try (var input = new FileInputStream(file);
            var output = resolver.openOutputStream(target)) {
          if (output == null) throw new IOException();
          copy(input, output, false);
        }
        check();
        values.clear();
        values.put(MediaStore.MediaColumns.IS_PENDING, 0);
        if (resolver.update(target, values, null, null) != 1) throw new IOException();
      } catch (Exception e) {
        resolver.delete(target, null, null);
        throw e;
      }
    }

    void copy(InputStream from, OutputStream into, boolean progress) throws IOException {
      byte[] b = new byte[131072];
      int n;
      while ((n = from.read(b)) != -1) {
        check();
        into.write(b, 0, n);
        if (progress) completed += n;
      }
    }
  }

  static void clear() {
    for (var job : jobs) if (!job.finished()) job.stop(true);
    jobs.clear();
  }
}
