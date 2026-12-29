package com.umer.deskpilot;

import static com.umer.deskpilot.BlinkDrop.size;
import static com.umer.deskpilot.PilotClient.object;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.hardware.biometrics.BiometricPrompt;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import com.google.zxing.integration.android.*;
import java.security.SecureRandom;
import java.text.DateFormat;
import java.util.*;
import javax.net.ssl.SSLException;
import org.json.*;

public final class MainActivity extends Remote {
  static volatile PilotClient current;
  static final int FILES = 721, FOLDER = 722;
  int page, bell = -1;
  boolean locked, checkRunning, waiting, retryIdentity, trustRequested, renewing;
  CancellationSignal unlockRequest;
  PilotClient pairing;
  TextView pulse, summary, receiveNote, permissionNote, filesHint, queueTitle;
  TextView[] measures;
  ProgressBar[] bars;
  LinearLayout pending, shared, queue;
  EditText draft;
  String composed = "", offerList = "", jobList = "";
  List<Uri> external = new ArrayList<>();
  Intent pendingIntent;
  List<BlinkDrop.Pick> picks = new ArrayList<>();
  final Runnable tick =
      new Runnable() {
        public void run() {
          if (!foreground || locked) return;
          if (api != null && api.expires > 0) {
            if (api.expires <= System.currentTimeMillis()) {
              sessionEnded();
              return;
            }
            poll();
            if (page == 2) refreshQueue();
          }
          ui.postDelayed(this, 2000);
        }
      };

  @Override
  protected void onCreate(Bundle bundle) {
    super.onCreate(bundle);
    shell();
    if (current == null) current = Vault.open(this);
    api = current;
    locked = api != null && Vault.prefs(this).getBoolean("locked", false);
    pendingIntent = getIntent();
    if (!locked) openPage(0);
    else lockedView();
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    pendingIntent = intent;
    if (foreground && !locked) readShare();
  }

  @Override
  protected void onResume() {
    super.onResume();
    foreground = true;
    if (locked) {
      unlock();
      return;
    }
    resumeSession();
  }

  void resumeSession() {
    readShare();
    if (api != null && api.expires <= System.currentTimeMillis()) {
      if (renewing) return;
      sessionEnded();
      return;
    }
    ui.removeCallbacks(tick);
    tick.run();
  }

  @Override
  protected void onPause() {
    foreground = false;
    ui.removeCallbacks(tick);
    stopRemote();
    super.onPause();
  }

  @Override
  protected void onStop() {
    super.onStop();
    if (!locked && api != null && Vault.prefs(this).getBoolean("locked", false)) {
      locked = true;
      lockedView();
    }
  }

  @Override
  protected void onDestroy() {
    if (unlockRequest != null) unlockRequest.cancel();
    if (pairing != null) pairing.close();
    commands.shutdownNow();
    net.shutdown();
    ui.removeCallbacksAndMessages(null);
    super.onDestroy();
  }

  @Override
  public void onBackPressed() {
    if (!locked && page != 0 && api != null) {
      openPage(0);
      return;
    }
    super.onBackPressed();
  }

  void lockedView() {
    if (draft != null) composed = draft.getText().toString();
    body.removeAllViews();
    nav.setVisibility(View.GONE);
    indicator.setText("Locked");
    var panel = card(body);
    illustration(panel);
    title(panel, "DeskPilot is locked");
    hint(panel, "Unlock to access your paired computer.");
    button(panel, "Unlock", true, this::unlock);
    button(
        panel,
        "Forget computer",
        () ->
            ask(
                "Disconnect?",
                "Remove this session and stop transfers.",
                "Forget",
                () -> disconnect(true)));
  }

  void unlock() {
    if (unlockRequest != null) return;
    unlockRequest = new CancellationSignal();
    new BiometricPrompt.Builder(this)
        .setTitle("Unlock DeskPilot")
        .setDeviceCredentialAllowed(true)
        .build()
        .authenticate(
            unlockRequest,
            getMainExecutor(),
            new BiometricPrompt.AuthenticationCallback() {
              @Override
              public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                unlockRequest = null;
                if (isDestroyed() || !locked) return;
                locked = false;
                openPage(page);
                if (foreground) resumeSession();
              }

              @Override
              public void onAuthenticationError(int code, CharSequence message) {
                unlockRequest = null;
              }
            });
  }

  void readShare() {
    Intent intent = pendingIntent;
    pendingIntent = null;
    if (intent == null) return;
    String action = intent.getAction();
    if ("deskpilot.transfers".equals(action)) {
      if (api != null) openPage(2);
      return;
    }
    if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) return;
    try {
      Set<Uri> uris = new LinkedHashSet<>();
      if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
        ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
        if (list != null) uris.addAll(list);
      } else {
        Uri one = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        if (one != null) uris.add(one);
      }
      ClipData clip = intent.getClipData();
      if (clip != null)
        for (int i = 0; i < clip.getItemCount(); i++)
          if (clip.getItemAt(i).getUri() != null) uris.add(clip.getItemAt(i).getUri());
      uris.removeIf(u -> u == null || !"content".equals(u.getScheme()));
      if (uris.size() > BlinkDrop.LIMIT) {
        notifyUser("Choose at most 500 files.");
        return;
      }
      picks.clear();
      external = new ArrayList<>(uris);
      if (!external.isEmpty()) {
        if (api != null) openPage(2);
        else landing();
        return;
      }
      CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
      if (text != null) {
        draft = null;
        composed = text.subSequence(0, Math.min(8192, text.length())).toString();
        if (api != null) openPage(3);
        else landing();
      }
    } catch (Exception ex) {
      notifyUser("Unable to read this share.");
    }
  }

  @Override
  void openPage(int index) {
    if (locked) return;
    stopRemote();
    if (draft != null) composed = draft.getText().toString();
    draft = null;
    screen = expanded = null;
    permissionText = null;
    measures = null;
    summary = null;
    pulse = null;
    filesHint = null;
    receiveNote = null;
    queue = null;
    body.removeAllViews();
    scroll.scrollTo(0, 0);
    page = index;
    if (api == null) {
      landing();
      return;
    }
    if (api.expires <= System.currentTimeMillis() && api.trusted()) {
      returnView();
      return;
    }
    nav.setVisibility(View.VISIBLE);
    navigation(page);
    headline =
        label(
            body,
            new String[] {"Overview", "Remote", "BlinkDrop", "Clipboard"}[page],
            28,
            WHITE,
            true,
            6);
    switch (page) {
      case 0 -> home();
      case 1 -> showRemote();
      case 2 -> transfers();
      case 3 -> clipboard();
    }
    update();
  }

  void landing() {
    body.removeAllViews();
    nav.setVisibility(View.GONE);
    indicator.setText("Not paired");
    indicator.setTextColor(SOFT);
    var intro = card(body);
    intro.setBackground(rounded(0xff172743, 21));
    tag(intro, "DESKPILOT   2.0");
    illustration(intro);
    label(intro, "Connect your PC", 25, WHITE, true, 7);
    hint(
        intro,
        "Choose Local network or Internet on your PC, then Start pairing. Check the six digits on"
            + " both devices.");
    var trust = new Switch(this);
    trust.setText("Trust this phone for 30 days");
    trust.setTextColor(WHITE);
    trust.setMinHeight(dp(48));
    trust.setChecked(trustRequested);
    trust.setOnCheckedChangeListener((v, on) -> trustRequested = on);
    intro.addView(trust, slot(intro, WRAP, 8));
    hint(intro, "With PC approval, reconnect without scanning while sharing is on.");
    button(
        intro,
        "Scan pairing code",
        true,
        () -> {
          try {
            new IntentIntegrator(this)
                .setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
                .setOrientationLocked(false)
                .setPrompt("Scan the QR code in DeskPilot on Windows")
                .setBeepEnabled(false)
                .initiateScan();
          } catch (Exception ex) {
            notifyUser("Camera unavailable. Paste an invitation instead.");
          }
        });
    button(
        intro,
        "Paste invitation",
        () -> {
          var box = box(null, false, 0);
          pad(box, 24, 4);
          var invite = field(box, "deskpilot://pair?…", 512, 3);
          new AlertDialog.Builder(this)
              .setTitle("Pair without a camera")
              .setMessage("Copy the active invitation in Connection on Windows. Keep it private.")
              .setView(box)
              .setPositiveButton("Connect", (d, i) -> pair(invite.getText().toString()))
              .setNegativeButton("Cancel", null)
              .show();
        });
    var help = card(body);
    title(help, "Which network?");
    hint(
        help, "At home, use Wi-Fi, Ethernet or a hotspot that allows devices to reach each other.");
    hint(
        help,
        "Away from home, choose Internet on Windows and scan its code here. This beta can use"
            + " Iroh’s public relays. Keep the PC awake and sharing on.");
    if (!external.isEmpty() || !composed.isEmpty())
      label(help, "Your share is waiting. Pair first, then confirm sending.", 14, MINT, true, 12);
  }

  void pair(String text) {
    if (locked || waiting || api != null) return;
    final PilotClient.Invitation invite;
    try {
      invite = PilotClient.Invitation.parse(text);
    } catch (Exception ex) {
      notifyUser("Scan a valid DeskPilot invitation from your PC.");
      return;
    }
    if (!invite.peer().isEmpty()) {
      ask(
          "Connect over the internet?",
          "Only continue if you created this code on your own PC. Iroh uses internet discovery and"
              + " may relay encrypted traffic. Network addresses are visible to infrastructure"
              + " providers.",
          "Connect",
          () -> beginPair(invite));
    } else beginPair(invite);
  }

  void beginPair(PilotClient.Invitation invite) {
    if (locked || waiting || api != null) return;
    final boolean enroll = trustRequested;
    waiting = true;
    String code = String.format(Locale.ROOT, "%06d", new SecureRandom().nextInt(1000000));
    var p = box(null, false, 0);
    pad(p, 22, 15);
    var number = label(p, "", 37, MINT, true, 0);
    number.setVisibility(View.GONE);
    number.setLetterSpacing(.13f);
    number.setGravity(Gravity.CENTER);
    var progress =
        hint(p, "Connecting to your PC… The six digits will appear when the request is sent.");
    AlertDialog modal =
        new AlertDialog.Builder(this)
            .setTitle(invite.peer().isEmpty() ? "Check " + invite.ip() : "Internet pairing")
            .setView(p)
            .setCancelable(false)
            .setNegativeButton(
                "Cancel",
                (d, i) -> {
                  waiting = false;
                  if (pairing != null) pairing.close();
                })
            .show();
    try {
      pairing = new PilotClient(invite);
    } catch (Exception ex) {
      waiting = false;
      modal.dismiss();
      notifyUser("Could not prepare a private connection.");
      return;
    }
    final var candidate = pairing;
    net.execute(
        () -> {
          try {
            if (enroll) candidate.requestedKey = Vault.publicKey();
            candidate.login(
                invite.key(),
                Build.MODEL,
                code,
                () ->
                    ui.post(
                        () -> {
                          if (candidate != pairing || !waiting || isDestroyed()) return;
                          number.setText(code);
                          number.setVisibility(View.VISIBLE);
                          progress.setText(
                              "Request sent. Approve only if the same six digits appear on your"
                                  + " PC.");
                        }));
            ui.post(
                () -> {
                  if (!waiting || candidate != pairing || isDestroyed()) {
                    candidate.close();
                    return;
                  }
                  waiting = false;
                  modal.dismiss();
                  pairing = null;
                  current = api = candidate;
                  quality = api.onlineMode() ? 0 : 1;
                  trustRequested = false;
                  connected = true;
                  if (enroll && !api.trusted())
                    notifyUser(
                        "Temporary session only. Update the Windows app to use trusted devices.");
                  try {
                    Vault.save(this, api);
                  } catch (Exception e) {
                    notifyUser("This session is available until the app closes.");
                  }
                  openPage(!external.isEmpty() ? 2 : !composed.isEmpty() ? 3 : 0);
                  if (foreground) {
                    ui.removeCallbacks(tick);
                    tick.run();
                  }
                });
          } catch (Exception e) {
            candidate.close();
            ui.post(
                () -> {
                  if (candidate != pairing || !waiting || isDestroyed()) return;
                  waiting = false;
                  modal.dismiss();
                  pairing = null;
                  String message;
                  if (e instanceof PilotClient.Failure failure) {
                    message =
                        switch (failure.code) {
                          case 401 ->
                              "That invitation has expired or was already used. Click New pairing"
                                  + " code and scan again.";
                          case 403 ->
                              "The PC declined or cancelled this request. Generate a new pairing"
                                  + " code to try again.";
                          case 409 ->
                              "Unlock the PC, close any pending approval and make sure fewer than"
                                  + " four devices are paired.";
                          default -> failure.getMessage();
                        };
                  } else if (e instanceof SSLException) {
                    message =
                        "The PC identity could not be verified. Check the time on both devices and"
                            + " generate a fresh code on Windows.";
                  } else if (e instanceof java.security.GeneralSecurityException) {
                    message = "Android could not create a device key. Try one-time pairing.";
                  } else if (candidate.onlineMode() && number.getVisibility() != View.VISIBLE) {
                    message =
                        "Could not reach the PC. Check that both devices are online, the PC is"
                            + " awake and Internet sharing is running. Public beta relays may be"
                            + " busy. Try again or use Local network.";
                  } else if (number.getVisibility() != View.VISIBLE) {
                    message =
                        "Couldn’t reach "
                            + invite.ip()
                            + ". On Windows, click Stop sharing. Choose the Wi-Fi or Ethernet"
                            + " address your phone can reach, then Start pairing and scan again."
                            + " Avoid host-only adapters. For VPN use, connect both devices and"
                            + " select the VPN address.";
                  } else {
                    message =
                        "The connection ended while awaiting approval. Open DeskPilot on the PC and"
                            + " check Activity. Generate a new code before trying again.";
                  }
                  new AlertDialog.Builder(this)
                      .setTitle("Couldn’t pair")
                      .setMessage(message)
                      .setPositiveButton("OK", null)
                      .show();
                });
          }
        });
  }

  void poll() {
    if (checkRunning || api == null || retryIdentity || renewing || api.expires == 0) return;
    checkRunning = true;
    final var pc = api;
    net.execute(
        () -> {
          try {
            var value = pc.get("/state");
            ui.post(
                () -> {
                  checkRunning = false;
                  if (api != pc || isDestroyed() || pc.expires == 0) return;
                  state = value;
                  connected = true;
                  if (foreground && !locked) {
                    int next = value.optInt("bell");
                    if (bell >= 0 && next != bell) ring();
                    bell = next;
                    update();
                  }
                });
          } catch (Exception ex) {
            ui.post(
                () -> {
                  checkRunning = false;
                  if (api != pc || isDestroyed() || pc.expires == 0) return;
                  connected = false;
                  if (ex instanceof PilotClient.Failure f && f.code == 401
                      || System.currentTimeMillis() > pc.expires) {
                    sessionEnded();
                    return;
                  }
                  if (ex instanceof javax.net.ssl.SSLPeerUnverifiedException
                      || ex instanceof javax.net.ssl.SSLHandshakeException
                          && ex.getCause() instanceof java.security.cert.CertificateException)
                    retryIdentity = true;
                  if (!locked) update();
                });
          }
        });
  }

  void ring() {
    try {
      ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 70);
      tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 1500);
      ui.postDelayed(tone::release, 2000);
    } catch (RuntimeException ignored) {
    }
  }

  void sessionEnded() {
    if (api == null) return;
    stopRemote();
    if (!api.trusted()) {
      disconnect(false);
      notifyUser("Session ended. Pair again on your PC.");
      return;
    }
    connected = false;
    BlinkDrop.clear();
    api.expires = 0;
    api.token = "";
    api.pauseInternet();
    state = new JSONObject();
    bell = -1;
    try {
      Vault.save(this, api);
    } catch (Exception ignored) {
    }
    if (!locked) openPage(0);
  }

  void endKeepingTrust() {
    var pc = api;
    if (pc == null || !pc.trusted() || renewing) return;
    renewing = true;
    net.execute(
        () -> {
          boolean success;
          try {
            var call =
                pc.http.newCall(
                    pc.request("/end")
                        .post(okhttp3.RequestBody.create("{}", PilotClient.JSON))
                        .build());
            call.timeout().timeout(10, java.util.concurrent.TimeUnit.SECONDS);
            PilotClient.read(call);
            success = true;
          } catch (Exception error) {
            success = false;
          }
          final boolean ended = success;
          ui.post(
              () -> {
                renewing = false;
                if (api != pc || isDestroyed()) return;
                sessionEnded();
                if (!ended)
                  notifyUser(
                      "Could not confirm the session ended on Windows. Use Revoke on the PC.");
              });
        });
  }

  void returnView() {
    nav.setVisibility(View.GONE);
    indicator.setText("Session ended");
    indicator.setTextColor(SOFT);
    var panel = card(body);
    tag(panel, "TRUSTED DEVICE");
    illustration(panel);
    label(panel, api.name, 24, WHITE, true, 8);
    hint(
        panel,
        api.addressLabel()
            + "   ·   Trusted until "
            + DateFormat.getDateInstance().format(new Date(api.trustedUntil)));
    hint(
        panel,
        "Start sharing on this PC in the same mode and unlock Windows. A new session uses the"
            + " duration selected on the PC.");
    button(panel, renewing ? "Connecting…" : "Reconnect", true, this::reconnect);
    button(
        panel,
        "Forget and pair again",
        () ->
            ask(
                "Forget this computer?",
                "This removes your local key. Choose Forget on Windows to remove the PC’s saved"
                    + " entry too.",
                "Forget",
                () -> disconnect(false)));
  }

  void reconnect() {
    if (locked || renewing || api == null) return;
    if (!api.trusted()) {
      disconnect(false);
      notifyUser("Trust expired. Scan a fresh code.");
      return;
    }
    var pc = api;
    renewing = true;
    openPage(0);
    net.execute(
        () -> {
          try {
            pc.resume(Vault.signingKey());
            ui.post(
                () -> {
                  renewing = false;
                  if (api != pc || isDestroyed()) return;
                  connected = true;
                  retryIdentity = false;
                  try {
                    Vault.save(this, pc);
                  } catch (Exception ignored) {
                    notifyUser("Session could not be saved.");
                  }
                  if (!locked) {
                    openPage(0);
                    if (foreground) resumeSession();
                  }
                });
          } catch (Exception error) {
            ui.post(
                () -> {
                  renewing = false;
                  if (api != pc || isDestroyed()) return;
                  pc.pauseInternet();
                  if (!locked) openPage(0);
                  if (error instanceof PilotClient.Failure failure && failure.code == 401)
                    notifyUser("Trust ended. Forget and pair again.");
                  else notifyUser("Check that the PC is unlocked and sharing in the same mode.");
                });
          }
        });
  }

  void disconnect(boolean notify) {
    var pc = api;
    stopRemote();
    BlinkDrop.clear();
    current = api = null;
    connected = locked = retryIdentity = renewing = false;
    bell = -1;
    monitor = 0;
    picks.clear();
    external.clear();
    Vault.clear(this);
    state = new JSONObject();
    composed = "";
    draft = null;
    if (pc != null)
      net.execute(
          () -> {
            try {
              if (notify) pc.post("/leave", object());
            } catch (Exception ignored) {
            } finally {
              pc.close();
            }
          });
    openPage(0);
  }

  void home() {
    var hero = card(body);
    hero.setBackground(rounded(0xff1b2c4b, 20));
    tag(hero, api.onlineMode() ? "INTERNET   ·   BETA" : "LOCAL NETWORK");
    label(hero, api.name, 24, WHITE, true, 5);
    pulse = hint(hero, "");
    var quick = line(hero);
    button(quick, "Remote", true, () -> openPage(1));
    button(quick, "BlinkDrop", () -> openPage(2));
    var performance = card(body);
    title(performance, "System activity");
    var data = line(performance);
    measures = new TextView[3];
    bars = new ProgressBar[3];
    for (int i = 0; i < 3; i++) {
      var col = box(data, false, 0);
      label(col, new String[] {"CPU", "RAM", "Disk"}[i], 13, SOFT, true, 0);
      measures[i] = label(col, "—", 23, WHITE, true, 3);
      bars[i] = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
      bars[i].setProgressTintList(android.content.res.ColorStateList.valueOf(i == 1 ? MINT : PALE));
      col.addView(bars[i], slot(col, 8, 4));
    }
    summary = hint(performance, "Waiting for your computer…");
    media(card(body));
    var settings = card(body);
    title(settings, "Session");
    hint(
        settings,
        "Paired until "
            + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(new Date(api.expires))
            + ". Windows controls which features are available.");
    if (api.trusted()) {
      label(
          settings,
          "Trusted until " + DateFormat.getDateInstance().format(new Date(api.trustedUntil)),
          14,
          MINT,
          true,
          10);
      button(
          settings,
          "End session and keep trust",
          () ->
              ask(
                  "End this session?",
                  "File transfers will stop. You can reconnect while the PC is sharing.",
                  "End session",
                  this::endKeepingTrust));
    }
    var auth = new Switch(this);
    auth.setText("Require phone unlock");
    auth.setTextColor(WHITE);
    auth.setChecked(Vault.prefs(this).getBoolean("locked", false));
    auth.setMinHeight(dp(48));
    auth.setOnCheckedChangeListener(
        (v, on) -> {
          if (on && !getSystemService(KeyguardManager.class).isDeviceSecure()) {
            notifyUser("Set up a phone PIN first.");
            v.setChecked(false);
            return;
          }
          Vault.prefs(this).edit().putBoolean("locked", on).apply();
        });
    settings.addView(auth, slot(settings, WRAP, 7));
    button(settings, "Request power action", this::power);
    button(
            settings,
            "Disconnect and forget",
            () ->
                ask(
                    "Disconnect from " + api.name + "?",
                    "Active transfers will stop. If the PC is offline, revoke the session there"
                        + " too.",
                    "Disconnect",
                    () -> disconnect(true)))
        .setTextColor(PINK);
  }

  void power() {
    if (!allow("power")) {
      notifyUser("Enable Power requests on Windows first.");
      return;
    }
    String[] options = {"Lock", "Sleep", "Hibernate", "Restart", "Shut down"};
    new AlertDialog.Builder(this)
        .setTitle("Request PC approval")
        .setItems(
            options,
            (d, i) -> {
              String action = new String[] {"lock", "sleep", "hibernate", "restart", "shutdown"}[i];
              ask(
                  options[i] + "?",
                  "Someone at the PC must confirm this request. Save your work first.",
                  "Request",
                  () -> submit("/power", object("action", action), "Power action approved."));
            })
        .show();
  }

  void submit(String route, JSONObject payload, String ok) {
    var pc = api;
    if (pc == null || locked) return;
    net.execute(
        () -> {
          try {
            boolean success = pc.post(route, payload).optBoolean("ok");
            ui.post(
                () -> {
                  if (api == pc)
                    notifyUser(success ? ok : "The PC could not complete this action.");
                });
          } catch (Exception ex) {
            ui.post(
                () -> {
                  if (api == pc) notifyUser("Request unavailable or declined on the PC.");
                });
          }
        });
  }

  void update() {
    if (api == null || locked) return;
    indicator.setText(
        connected
            ? state.optBoolean("available", true) ? "Connected" : "PC paused"
            : retryIdentity ? "Pair again" : "Reconnecting");
    indicator.setTextColor(connected ? MINT : PINK);
    if (page == 0) {
      pulse.setText(
          api.addressLabel()
              + "   ·   "
              + (retryIdentity
                  ? "PC identity changed. Disconnect and pair again."
                  : connected ? "Private connection" : "Check your network and PC"));
      JSONObject data = state.optJSONObject("stats");
      if (data != null && connected) {
        for (int i = 0; i < 3; i++) {
          int value = data.optInt(new String[] {"cpu", "ram", "disk"}[i]);
          measures[i].setText(value + "%");
          bars[i].setProgress(value);
        }
        int battery = data.optInt("battery", -1);
        summary.setText(
            size(data.optLong("available"))
                + " free disk   ·   "
                + size(data.optLong("total"))
                + " RAM\n↓  "
                + size(data.optLong("down"))
                + "/s      ↑  "
                + size(data.optLong("up"))
                + "/s"
                + (battery >= 0 && battery <= 100 ? "    ·    " + battery + "% power" : ""));
      } else if (!connected) summary.setText("Last reading. Waiting for the PC to reconnect.");
    } else if (page == 1) updateRemote();
    else if (page == 2) refreshTransfers();
    else if (page == 3) {
      String text = allow("notes") ? state.optString("note") : "";
      receiveNote.setText(text.isEmpty() ? "No text shared yet." : text);
      permissionNote.setText(
          allow("notes")
              ? "Text is sent only when you tap Send."
              : "Enable text sharing in Windows Overview.");
    }
  }

  void clipboard() {
    var send = card(body);
    title(send, "Send to Windows");
    permissionNote = hint(send, "");
    draft = field(send, "Paste text or a link here", 8192, 5);
    draft.setText(composed);
    button(
        send,
        "Send to PC",
        true,
        () -> {
          if (!allow("notes")) {
            notifyUser("Enable text sharing on your PC.");
            return;
          }
          if (draft.length() > 0)
            submit(
                "/note",
                object("text", draft.getText().toString()),
                "Sent to the DeskPilot Clipboard tab.");
        });
    var receive = card(body);
    title(receive, "From your PC");
    receiveNote = label(receive, "", 16, WHITE, false, 12);
    receiveNote.setTextIsSelectable(true);
    button(
        receive,
        "Copy text",
        () -> {
          String text = state.optString("note");
          if (allow("notes") && !text.isEmpty()) {
            getSystemService(ClipboardManager.class)
                .setPrimaryClip(ClipData.newPlainText("DeskPilot", text));
            if (Build.VERSION.SDK_INT < 33) notifyUser("Copied.");
          }
        });
  }

  void transfers() {
    var send = card(body);
    title(send, "Send to " + api.name);
    filesHint = hint(send, "");
    var row = line(send);
    button(row, "Choose files", true, () -> select(false));
    button(row, "Folder", () -> select(true));
    pending = box(send, false, 6);
    review();
    var incoming = card(body);
    title(incoming, "From your PC");
    hint(incoming, "Save verified files to Download/BlinkDrop.");
    shared = box(incoming, false, 6);
    offerList = "";
    var items = card(body);
    queueTitle = title(items, "Transfers");
    queue = box(items, false, 4);
    button(
        items,
        "Clear finished",
        () -> {
          BlinkDrop.jobs.removeIf(BlinkDrop.Job::finished);
          jobList = "";
          refreshQueue();
        });
    jobList = "";
    refreshQueue();
  }

  void select(boolean tree) {
    if (!allow("files")) {
      notifyUser("Enable BlinkDrop in Windows Overview.");
      return;
    }
    Intent intent =
        new Intent(tree ? Intent.ACTION_OPEN_DOCUMENT_TREE : Intent.ACTION_OPEN_DOCUMENT);
    if (!tree)
      intent
          .addCategory(Intent.CATEGORY_OPENABLE)
          .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
          .setType("*/*");
    try {
      startActivityForResult(intent, tree ? FOLDER : FILES);
    } catch (Exception ex) {
      notifyUser("No system picker is available.");
    }
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    var qr = IntentIntegrator.parseActivityResult(request, result, data);
    if (qr != null) {
      if (qr.getContents() != null) pair(qr.getContents());
      return;
    }
    super.onActivityResult(request, result, data);
    if (result != RESULT_OK || data == null || api == null || request != FILES && request != FOLDER)
      return;
    List<Uri> list = new ArrayList<>();
    ClipData clip = data.getClipData();
    if (clip != null) {
      for (int i = 0; i < clip.getItemCount(); i++) list.add(clip.getItemAt(i).getUri());
    } else if (data.getData() != null) list.add(data.getData());
    inspect(list, request == FOLDER);
  }

  void inspect(List<Uri> list, boolean isFolder) {
    if (list.isEmpty() || list.size() > BlinkDrop.LIMIT) {
      notifyUser("Choose 1 to 500 files.");
      return;
    }
    PilotClient pc = api;
    notifyUser("Reading selection…");
    net.execute(
        () -> {
          try {
            List<BlinkDrop.Pick> all = new ArrayList<>();
            for (Uri uri : list) {
              if (isFolder) BlinkDrop.tree(getContentResolver(), uri, all);
              else all.add(BlinkDrop.pick(getContentResolver(), uri));
            }
            ui.post(
                () -> {
                  if (pc != api || isDestroyed()) return;
                  picks = all;
                  external.clear();
                  if (!locked && page == 2) review();
                  if (all.isEmpty()) notifyUser("This folder is empty.");
                });
          } catch (Exception ex) {
            ui.post(
                () ->
                    notifyUser(
                        "Choose readable files with compatible names, up to 500 per batch."));
          }
        });
  }

  void review() {
    pending.removeAllViews();
    if (!external.isEmpty()) {
      hint(pending, external.size() + " shared item(s) waiting.");
      button(pending, "Review shared files", () -> inspect(new ArrayList<>(external), false));
      button(
          pending,
          "Discard",
          () -> {
            external.clear();
            review();
          });
      return;
    }
    if (picks.isEmpty()) return;
    tag(pending, "READY TO SEND");
    for (int i = 0; i < Math.min(4, picks.size()); i++) {
      var pick = picks.get(i);
      hint(pending, (pick.folder().isEmpty() ? "" : pick.folder() + "/") + pick.name());
    }
    if (picks.size() > 4) hint(pending, "And " + (picks.size() - 4) + " more");
    button(
        pending,
        "Send " + picks.size() + " to " + api.name,
        true,
        () -> {
          if (!allow("files")) {
            notifyUser("Wait for the PC and enable BlinkDrop.");
            return;
          }
          var list = new ArrayList<BlinkDrop.Job>();
          for (var pick : picks) list.add(new BlinkDrop.Job(api, pick));
          BlinkDrop.jobs.addAll(list);
          picks.clear();
          review();
          startQueue();
        });
    button(
        pending,
        "Remove selection",
        () -> {
          picks.clear();
          review();
        });
  }

  void startQueue() {
    if (!foreground || locked) return;
    try {
      startForegroundService(new Intent(this, TransferService.class));
      if (Build.VERSION.SDK_INT >= 33
          && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
              != android.content.pm.PackageManager.PERMISSION_GRANTED
          && !Vault.prefs(this).getBoolean("asked", false)) {
        Vault.prefs(this).edit().putBoolean("asked", true).apply();
        requestPermissions(new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, 61);
      }
    } catch (RuntimeException ex) {
      for (var job : BlinkDrop.jobs) if (job.stage == BlinkDrop.Stage.QUEUED) job.stop(false);
      notifyUser("Android paused background transfers. Retry while the app is open.");
    }
    refreshQueue();
  }

  void saveFiles(JSONArray files) {
    if (!allow("files")) return;
    try {
      var list = new ArrayList<BlinkDrop.Job>();
      for (int i = 0; i < files.length(); i++) {
        var job = new BlinkDrop.Job(api, files.getJSONObject(i));
        if (BlinkDrop.jobs.stream().noneMatch(j -> job.id.equals(j.id) && !j.finished()))
          list.add(job);
      }
      if (list.isEmpty()) {
        notifyUser("Already queued.");
        return;
      }
      BlinkDrop.jobs.addAll(list);
      startQueue();
    } catch (Exception ex) {
      notifyUser("One or more files are unavailable.");
    }
  }

  void refreshTransfers() {
    if (shared == null) return;
    filesHint.setText(
        allow("files")
            ? "Select files or a folder, then review and send."
            : "Connect and enable BlinkDrop in Windows Overview.");
    JSONArray files = allow("files") ? state.optJSONArray("offers") : null;
    String signature = files == null ? "none" : files.toString();
    if (signature.equals(offerList)) return;
    shared.removeAllViews();
    offerList = signature;
    if (files == null || files.length() == 0) {
      hint(shared, "Files offered from the PC will appear here.");
      return;
    }
    if (files.length() > 1)
      button(shared, "Save all " + files.length() + " files", true, () -> saveFiles(files));
    for (int i = 0; i < files.length(); i++) {
      var file = files.optJSONObject(i);
      if (file == null) continue;
      var path = file.optString("folder");
      label(
          shared, (path.isEmpty() ? "" : path + "/") + file.optString("name"), 15, WHITE, true, 14);
      button(
          shared,
          "Save   ·   " + size(file.optLong("bytes")),
          () -> saveFiles(new JSONArray().put(file)));
    }
  }

  void refreshQueue() {
    if (queue == null || api == null || page != 2 || locked) return;
    StringBuilder sig = new StringBuilder("queue");
    for (var j : BlinkDrop.jobs)
      sig.append(System.identityHashCode(j)).append(j.stage).append(j.completed);
    if (jobList.equals(sig.toString())) return;
    jobList = sig.toString();
    queue.removeAllViews();
    queueTitle.setText("Transfers   ·   " + BlinkDrop.jobs.size());
    if (BlinkDrop.jobs.isEmpty()) {
      hint(queue, "No transfers this session.");
      return;
    }
    int visible = 0;
    for (var job : BlinkDrop.jobs) {
      if (job.finished() && ++visible > 12) continue;
      label(queue, job.label(), 14, WHITE, true, 14);
      label(queue, job.status(), 13, job.stage == BlinkDrop.Stage.FAILED ? PINK : MINT, false, 4);
      if (job.finished()) continue;
      if (job.total > 0) {
        ProgressBar progress =
            new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgress((int) (100.0 * job.completed / job.total));
        queue.addView(progress, slot(queue, 8, 6));
      }
      var options = line(queue);
      if (job.stage == BlinkDrop.Stage.PAUSED || job.stage == BlinkDrop.Stage.FAILED) {
        button(
            options,
            job.stage == BlinkDrop.Stage.PAUSED ? "Resume" : "Retry",
            () -> {
              if (!allow("files")) {
                notifyUser("Check the PC connection and permission.");
                return;
              }
              if (job.stage != BlinkDrop.Stage.FAILED && job.stage != BlinkDrop.Stage.PAUSED)
                return;
              job.paused = false;
              job.stage = BlinkDrop.Stage.QUEUED;
              startQueue();
            });
      } else
        button(
            options,
            "Pause",
            () -> {
              job.stop(false);
              refreshQueue();
            });
      button(
              options,
              "Cancel",
              () -> {
                job.stop(true);
                refreshQueue();
              })
          .setTextColor(PINK);
    }
    if (visible > 12) hint(queue, "And " + (visible - 12) + " other finished transfers.");
  }
}
