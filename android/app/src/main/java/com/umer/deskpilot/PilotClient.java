package com.umer.deskpilot;

import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.*;
import okhttp3.*;
import org.json.*;

final class PilotClient {
  static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
  static final MediaType BINARY = MediaType.get("application/octet-stream");

  static final class Failure extends IOException {
    final int code;

    Failure(int status) {
      super(
          switch (status) {
            case 401 -> "The session ended. Pair again on the PC.";
            case 403 -> "The PC declined or the permission is off.";
            case 404 -> "This file was withdrawn.";
            case 409 -> "The PC is busy or the file changed.";
            case 429 -> "The PC is busy. Try again shortly.";
            case 400 -> "Check the filename, file size and free space.";
            default -> "PC request failed (" + status + ").";
          });
      code = status;
    }
  }

  record Invitation(String ip, int port, String pin, String key, String peer) {
    Invitation(String ip, int port, String pin, String key) {
      this(ip, port, pin, key, "");
    }

    static Invitation parse(String text) throws Exception {
      if (text == null || text.length() > 512) throw new IOException();
      URI uri = new URI(text.trim());
      if (!"deskpilot".equals(uri.getScheme())
          || !"pair".equals(uri.getRawAuthority())
          || !uri.getRawPath().isEmpty()
          || uri.getRawFragment() != null
          || uri.getRawQuery() == null) throw new IOException();
      Map<String, String> parts = new HashMap<>();
      for (String field : uri.getRawQuery().split("&", -1)) {
        String[] p = field.split("=", -1);
        if (p.length != 2 || parts.put(p[0], p[1]) != null) throw new IOException();
      }
      if (parts.size() != (parts.containsKey("peer") ? 5 : 4)
          || parts.containsKey("peer") && parts.get("peer").isEmpty()) throw new IOException();
      String key = parts.getOrDefault("key", "");
      if (!key.matches("[a-f0-9]{64}")) throw new IOException();
      var invite =
          new Invitation(
              parts.getOrDefault("ip", ""),
              Integer.parseInt(parts.getOrDefault("port", "0")),
              parts.getOrDefault("pin", ""),
              key,
              parts.getOrDefault("peer", ""));
      invite.validate();
      return invite;
    }

    void validate() throws IOException {
      if (!peer.isEmpty()
          && (!peer.matches("[0-9a-f]{64}") || !ip.equals("127.0.0.1") || port != 47931))
        throw new IOException();
      if (!pin.matches("[a-f0-9]{64}") || port < 1024 || port > 65535) throw new IOException();
      String[] fields = ip.split("\\.", -1);
      if (fields.length != 4) throw new IOException();
      for (String f : fields)
        if (!f.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(f) > 255) throw new IOException();
      int a = Integer.parseInt(fields[0]), b = Integer.parseInt(fields[1]);
      if (!(a == 10
          || a == 192 && b == 168
          || a == 172 && b >= 16 && b <= 31
          || a == 100 && b >= 64 && b <= 127
          || ip.equals("127.0.0.1"))) throw new IOException();
    }
  }

  static String hex(byte[] data) {
    StringBuilder s = new StringBuilder(data.length * 2);
    for (byte b : data)
      s.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
    return s.toString();
  }

  static JSONObject object(Object... pairs) {
    JSONObject output = new JSONObject();
    try {
      for (int i = 0; i < pairs.length; i += 2) output.put((String) pairs[i], pairs[i + 1]);
    } catch (JSONException ex) {
      throw new IllegalArgumentException(ex);
    }
    return output;
  }

  final String ip, pin, peer;
  private InternetLink link;
  String deviceId = "";
  long trustedUntil;

  boolean trusted() {
    return !deviceId.isEmpty() && trustedUntil > System.currentTimeMillis();
  }

  boolean onlineMode() {
    return !peer.isEmpty();
  }

  String addressLabel() {
    return onlineMode() ? "Internet" : ip;
  }

  private synchronized String base() throws IOException {
    if (closed) throw new IOException();
    if (!onlineMode()) return "https://" + ip + ":" + port;
    try {
      if (link == null) link = new InternetLink();
      return "https://127.0.0.1:" + link.port(peer);
    } catch (LinkageError e) {
      throw new IOException("Internet mode unavailable on this device", e);
    }
  }

  synchronized void pauseInternet() {
    if (link != null) {
      link.close();
      link = null;
    }
    http.connectionPool().evictAll();
  }

  final int port;
  final OkHttpClient http;
  String name, token;
  long expires;
  volatile boolean closed;

  PilotClient(Invitation invite) throws Exception {
    invite.validate();
    ip = invite.ip();
    port = invite.port();
    pin = invite.pin();
    peer = invite.peer();
    X509TrustManager trust =
        new X509TrustManager() {
          public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
          }

          public void checkClientTrusted(X509Certificate[] chain, String type)
              throws CertificateException {
            throw new CertificateException();
          }

          public void checkServerTrusted(X509Certificate[] chain, String type)
              throws CertificateException {
            if (chain == null || chain.length == 0) throw new CertificateException();
            try {
              String actual =
                  hex(MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded()));
              if (!pin.equals(actual)) throw new CertificateException("PC identity changed");
              chain[0].checkValidity();
            } catch (GeneralSecurityException e) {
              throw new CertificateException(e);
            }
          }
        };
    SSLContext tls = SSLContext.getInstance("TLS");
    tls.init(null, new TrustManager[] {trust}, null);
    http =
        new OkHttpClient.Builder()
            .sslSocketFactory(tls.getSocketFactory(), trust)
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build();
  }

  String requestedKey;

  void login(String key, String model, String code, Runnable onSent) throws Exception {
    // Post the comparison digits to the UI only after TLS validation and sending the request.
    OkHttpClient loginClient =
        http.newBuilder()
            .eventListener(
                new okhttp3.EventListener() {
                  @Override
                  public void requestBodyEnd(Call call, long bytes) {
                    if (!closed && !call.isCanceled()) onSent.run();
                  }
                })
            .build();
    var payload = object("key", key, "name", model, "code", code);
    if (requestedKey != null) payload.put("publicKey", requestedKey);
    Call login =
        loginClient.newCall(
            request("/pair").post(RequestBody.create(payload.toString(), JSON)).build());
    acceptSession(read(login));
    requestedKey = null;
  }

  void acceptSession(JSONObject session) throws Exception {
    deviceId = session.isNull("deviceId") ? "" : session.optString("deviceId", "");
    trustedUntil = session.optLong("trustedUntil", 0);
    token = session.getString("token");
    name = session.getString("name");
    expires = session.getLong("expires");
    if (!token.matches("[0-9a-f]{64}")) throw new IOException();
  }

  void resume(PrivateKey signingKey) throws Exception {
    if (!trusted()) throw new Failure(401);
    String challenge = post("/trusted/challenge", object("id", deviceId)).getString("challenge");
    if (!challenge.matches("DeskPilot-v2/" + pin + "/" + deviceId + "/[0-9a-f]{64}")
        || !deviceId.matches("[0-9a-f]{32}")) throw new IOException("Invalid challenge");
    Signature signer = Signature.getInstance("SHA256withECDSA");
    signer.initSign(signingKey);
    signer.update(challenge.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    String signature = Base64.getEncoder().encodeToString(signer.sign());
    acceptSession(post("/trusted/resume", object("id", deviceId, "signature", signature)));
  }

  Request.Builder request(String route) throws IOException {
    if (closed || !route.startsWith("/") || route.startsWith("//")) throw new IOException();
    Request.Builder builder = new Request.Builder().url(base() + route);
    if (token != null) builder.header("Authorization", "Bearer " + token);
    return builder;
  }

  Call call(String route) throws IOException {
    return http.newCall(request(route).build());
  }

  static Response checked(Call call) throws IOException {
    Response response = call.execute();
    if (!response.isSuccessful()) {
      int code = response.code();
      response.close();
      throw new Failure(code);
    }
    return response;
  }

  JSONObject get(String route) throws Exception {
    return read(call(route));
  }

  JSONObject post(String route, JSONObject value) throws Exception {
    return send(route, RequestBody.create(value.toString(), JSON));
  }

  JSONObject send(String route, RequestBody body) throws Exception {
    return read(http.newCall(request(route).post(body).build()));
  }

  static JSONObject read(Call call) throws Exception {
    try (Response response = checked(call)) {
      return new JSONObject(response.body().string());
    }
  }

  void close() {
    closed = true;
    http.dispatcher().cancelAll();
    pauseInternet();
  }
}
