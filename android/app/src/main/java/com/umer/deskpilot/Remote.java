package com.umer.deskpilot;

import static com.umer.deskpilot.PilotClient.object;

import android.app.*;
import android.graphics.*;
import android.media.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.*;
import org.json.*;

abstract class Remote extends Design {
  final ExecutorService net = Executors.newFixedThreadPool(5);
  final ExecutorService commands = Executors.newSingleThreadExecutor();
  volatile PilotClient api;
  volatile boolean foreground;
  volatile int commandGeneration;
  private volatile int screenGeneration, audioGeneration;
  private volatile boolean playing, sounding;
  private volatile Call latest, audio;
  JSONObject state = new JSONObject();
  TextView liveButton, soundButton, permissionText, monitorButton;
  Viewport screen, expanded;
  Dialog fullscreen;
  volatile int monitor, quality = 1;
  volatile boolean connected;
  private long lastMessage;
  private final AtomicInteger pendingCommands = new AtomicInteger();

  boolean allow(String key) {
    JSONObject r = state.optJSONObject("rights");
    return connected
        && r != null
        && r.optBoolean(key)
        && (state.optBoolean("available") || key.equals("files"));
  }

  void warn(String message) {
    long now = android.os.SystemClock.uptimeMillis();
    if (now - lastMessage > 1500) {
      notifyUser(message);
      lastMessage = now;
    }
  }

  void key(String action) {
    control(object("action", action));
  }

  void control(JSONObject body) {
    if (!allow("input")) {
      warn("Enable mouse and keyboard on the PC first.");
      return;
    }
    PilotClient client = api;
    int generation = commandGeneration;
    if (pendingCommands.incrementAndGet() > 8) {
      pendingCommands.decrementAndGet();
      return;
    }
    commands.execute(
        () -> {
          pendingCommands.decrementAndGet();
          if (generation != commandGeneration || client != api || !foreground || client == null)
            return;
          try {
            var command =
                client.http.newCall(
                    client
                        .request("/control")
                        .post(RequestBody.create(body.toString(), PilotClient.JSON))
                        .build());
            command.timeout().timeout(3, TimeUnit.SECONDS);
            PilotClient.read(command);
          } catch (Exception e) {
            ui.post(
                () -> {
                  if (client == api && generation == commandGeneration) {
                    commandGeneration++;
                    warn("Control paused. Check permissions and connection.");
                  }
                });
          }
        });
  }

  void controls(LinearLayout group, String... pairs) {
    var row = line(group);
    for (int i = 0; i < pairs.length; i += 2) {
      String action = pairs[i + 1];
      button(row, pairs[i], () -> key(action));
    }
  }

  void showRemote() {
    var live = card(body);
    title(live, "Desktop");
    permissionText = hint(live, "Checking permissions…");
    screen = new Viewport();
    live.addView(screen, slot(live, 190, 12));
    screen.setVisibility(View.GONE);
    var row = line(live);
    liveButton =
        button(
            row,
            "View screen",
            true,
            () -> {
              if (playing) stopScreen();
              else beginScreen();
            });
    soundButton =
        button(
            row,
            "PC audio",
            () -> {
              if (sounding) stopSound();
              else beginSound();
            });
    var choices = line(live);
    monitorButton = button(choices, "Monitor " + (monitor + 1), this::chooseDisplay);
    String[] names = {"640 px", "960 px", "1440 px", "1920 px"};
    TextView detail =
        button(choices, (new int[] {640, 960, 1440, 1920})[quality] + " px", () -> {});
    detail.setOnClickListener(
        v ->
            new AlertDialog.Builder(this)
                .setTitle("Maximum stream width")
                .setSingleChoiceItems(
                    names,
                    quality,
                    (d, i) -> {
                      quality = i;
                      detail.setText((new int[] {640, 960, 1440, 1920})[quality] + " px");
                      d.dismiss();
                    })
                .show());
    button(choices, "Expand", this::expand);
    var mouse = card(body);
    title(mouse, "Touchpad");
    hint(
        mouse,
        "Tap to click. Use two fingers to scroll or tap with two fingers for a right click.");
    var pad = new Trackpad();
    pad.setText("•   •   •");
    pad.setTextSize(22);
    pad.setTextColor(PALE);
    pad.setGravity(Gravity.CENTER);
    pad.setBackground(rounded(0xff1e304c, 14));
    pad.setContentDescription("Touchpad");
    pad.setClickable(true);
    pad.setFocusable(true);
    mouse.addView(pad, slot(mouse, 168, 12));
    controls(mouse, "Left click", "click", "Right click", "context");
    var typing = card(body);
    title(typing, "Keyboard");
    var field = field(typing, "Type into the active PC window", 1000, 1);
    field.setSingleLine(true);
    button(
        typing,
        "Send keystrokes",
        true,
        () -> {
          if (!allow("input")) {
            warn("Enable input on your PC first.");
            return;
          }
          if (field.length() > 0) {
            control(object("action", "text", "text", field.getText().toString()));
            field.setText("");
          }
        });
    controls(typing, "Tab", "tab", "Space", "space", "⌫", "back", "Enter", "enter");
    controls(typing, "←", "left", "↑", "up", "↓", "down", "→", "right");
    var slides = card(body);
    title(slides, "Presentation");
    controls(slides, "Start  ·  F5", "present", "End  ·  Esc", "escape");
    controls(slides, "‹   Previous", "prevSlide", "Next   ›", "nextSlide");
    var media = card(body);
    media(media);
    updateRemote();
  }

  void media(LinearLayout box) {
    title(box, "Media controls");
    controls(box, "Previous", "previous", "Play / pause", "play", "Next", "next");
    controls(box, "Quieter", "volumeDown", "Mute", "mute", "Louder", "volumeUp");
  }

  void updateRemote() {
    if (permissionText == null) return;
    permissionText.setText(
        "Screen "
            + (allow("screen") ? "on" : "off")
            + "   ·   Input "
            + (allow("input") ? "on" : "off")
            + "   ·   Sound "
            + (allow("audio") ? "on" : "off")
            + "\nChange permissions in Windows Overview.");
    if (!allow("screen") && playing) stopScreen();
    if (!allow("audio") && sounding) stopSound();
  }

  void chooseDisplay() {
    JSONArray list = state.optJSONArray("displays");
    if (list == null || list.length() == 0) {
      warn("Enable desktop viewing on the PC first.");
      return;
    }
    String[] labels = new String[list.length()];
    for (int i = 0; i < list.length(); i++) {
      var display = list.optJSONObject(i);
      labels[i] =
          "Monitor "
              + (i + 1)
              + "    "
              + display.optInt("width")
              + " × "
              + display.optInt("height")
              + (display.optBoolean("primary") ? "   ·   Main" : "");
    }
    new AlertDialog.Builder(this)
        .setTitle("Choose monitor")
        .setItems(
            labels,
            (d, i) -> {
              boolean restart = playing;
              stopScreen();
              monitor = i;
              monitorButton.setText("Monitor " + (i + 1));
              if (restart) beginScreen();
            })
        .show();
  }

  void beginScreen() {
    if (!allow("screen")) {
      warn("Enable View desktop in Windows Overview.");
      return;
    }
    if (playing) return;
    playing = true;
    liveButton.setText("Stop view");
    screen.setVisibility(View.VISIBLE);
    screen.setKeepScreenOn(true);
    fetch(++screenGeneration);
  }

  void fetch(int generation) {
    var client = api;
    if (!playing || !foreground || generation != screenGeneration || client == null) return;
    int width = new int[] {640, 960, 1440, 1920}[quality],
        compression = new int[] {50, 64, 75, 84}[quality];
    net.execute(
        () -> {
          try {
            var call =
                client.call(
                    "/frame?display=" + monitor + "&width=" + width + "&quality=" + compression);
            latest = call;
            if (!playing || generation != screenGeneration) return;
            call.timeout().timeout(10, TimeUnit.SECONDS);
            try (var res = PilotClient.checked(call)) {
              Bitmap bitmap = BitmapFactory.decodeStream(res.body().byteStream());
              if (bitmap == null) throw new IOException();
              ui.post(
                  () -> {
                    if (!playing || generation != screenGeneration) return;
                    screen.update(bitmap);
                    if (expanded != null) expanded.update(bitmap);
                    ui.postDelayed(() -> fetch(generation), 80);
                  });
            }
          } catch (Exception e) {
            ui.post(
                () -> {
                  if (generation != screenGeneration) return;
                  if (e instanceof PilotClient.Failure f && f.code == 429) {
                    ui.postDelayed(() -> fetch(generation), 320);
                    return;
                  }
                  stopScreen();
                  warn("Screen unavailable. Check the monitor and permission.");
                });
          }
        });
  }

  void expand() {
    if (!playing) beginScreen();
    if (!playing || fullscreen != null) return;
    fullscreen = new Dialog(this, android.R.style.Theme_Material_NoActionBar_Fullscreen);
    fullscreen
        .getWindow()
        .addFlags(
            WindowManager.LayoutParams.FLAG_SECURE
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    FrameLayout layer = new FrameLayout(this);
    expanded = new Viewport();
    layer.addView(expanded, MATCH, MATCH);
    TextView close = label(null, "  ×   Close  ", 15, WHITE, true, 0);
    pad(close, 10, 10);
    close.setBackground(rounded(0xc9243559, 20));
    close.setOnClickListener(
        v -> {
          if (fullscreen != null) fullscreen.dismiss();
        });
    var pos = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.END);
    pos.setMargins(dp(10), dp(30), dp(12), 0);
    layer.addView(close, pos);
    fullscreen.setContentView(layer);
    fullscreen.setOnDismissListener(
        d -> {
          expanded = null;
          fullscreen = null;
        });
    fullscreen.show();
    fullscreen.getWindow().setLayout(MATCH, MATCH);
  }

  void stopScreen() {
    playing = false;
    screenGeneration++;
    if (latest != null) latest.cancel();
    if (fullscreen != null) fullscreen.dismiss();
    if (screen != null) {
      screen.update(null);
      screen.setVisibility(View.GONE);
      screen.setKeepScreenOn(false);
    }
    if (liveButton != null) liveButton.setText("View screen");
  }

  void beginSound() {
    if (!allow("audio")) {
      warn("Enable Stream PC audio on the PC.");
      return;
    }
    PilotClient client = api;
    if (sounding || client == null) return;
    sounding = true;
    int generation = ++audioGeneration;
    soundButton.setText("Stop audio");
    net.execute(
        () -> {
          AudioTrack track = null;
          try {
            Call request = client.call("/sound");
            audio = request;
            if (!sounding || generation != audioGeneration) return;
            try (var response = PilotClient.checked(request)) {
              int rate = Integer.parseInt(response.header("X-Sample-Rate", "48000"));
              if (rate < 8000 || rate > 192000) throw new IOException();
              int mask = AudioFormat.CHANNEL_OUT_MONO, format = AudioFormat.ENCODING_PCM_16BIT;
              track =
                  new AudioTrack.Builder()
                      .setAudioAttributes(
                          new AudioAttributes.Builder()
                              .setUsage(AudioAttributes.USAGE_MEDIA)
                              .build())
                      .setAudioFormat(
                          new AudioFormat.Builder()
                              .setChannelMask(mask)
                              .setEncoding(format)
                              .setSampleRate(rate)
                              .build())
                      .setBufferSizeInBytes(
                          Math.max(rate / 4, AudioTrack.getMinBufferSize(rate, mask, format)))
                      .setTransferMode(AudioTrack.MODE_STREAM)
                      .build();
              track.play();
              var input = response.body().byteStream();
              byte[] buf = new byte[8192];
              int n, remaining = 0;
              while (sounding
                  && audioGeneration == generation
                  && (n = input.read(buf, remaining, buf.length - remaining)) >= 0) {
                n += remaining;
                int count = n & ~1;
                if (count > 0 && track.write(buf, 0, count) < 0) throw new IOException();
                remaining = n - count;
                if (remaining == 1) buf[0] = buf[count];
              }
            }
          } catch (Exception ignored) {
          } finally {
            if (track != null) track.release();
            ui.post(
                () -> {
                  if (generation == audioGeneration) {
                    stopSound();
                    warn("Audio ended. Check PC audio output and permissions.");
                  }
                });
          }
        });
  }

  void stopSound() {
    sounding = false;
    audioGeneration++;
    if (audio != null) audio.cancel();
    if (soundButton != null) soundButton.setText("PC audio");
  }

  void stopRemote() {
    commandGeneration++;
    stopScreen();
    stopSound();
  }

  final class Viewport extends View {
    Bitmap image;
    JSONObject pendingTap;
    RectF target = new RectF();
    float zoom = 1, dx, dy, lastX, lastY;
    final ScaleGestureDetector scale;
    final GestureDetector touch;

    Viewport() {
      super(Remote.this);
      setFocusable(true);
      setClickable(true);
      setContentDescription("Live PC screen. Tap to click, pinch to zoom, double tap to fit.");
      setBackgroundColor(0xff070c16);
      scale =
          new ScaleGestureDetector(
              Remote.this,
              new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                public boolean onScale(ScaleGestureDetector gesture) {
                  float old = zoom;
                  zoom = Math.max(1, Math.min(5, zoom * gesture.getScaleFactor()));
                  dx =
                      (dx + getWidth() / 2f - gesture.getFocusX()) * zoom / old
                          - getWidth() / 2f
                          + gesture.getFocusX();
                  dy =
                      (dy + getHeight() / 2f - gesture.getFocusY()) * zoom / old
                          - getHeight() / 2f
                          + gesture.getFocusY();
                  invalidate();
                  return true;
                }
              });
      touch =
          new GestureDetector(
              Remote.this,
              new GestureDetector.SimpleOnGestureListener() {
                public boolean onDown(MotionEvent event) {
                  return true;
                }

                public boolean onSingleTapConfirmed(MotionEvent e) {
                  if (playing
                      && image != null
                      && isAttachedToWindow()
                      && target.contains(e.getX(), e.getY())
                      && allow("input")) {
                    pendingTap =
                        object(
                            "action",
                            "tap",
                            "display",
                            monitor,
                            "x",
                            (e.getX() - target.left) / target.width(),
                            "y",
                            (e.getY() - target.top) / target.height());
                    performClick();
                  }
                  return true;
                }

                public boolean onDoubleTap(MotionEvent e) {
                  zoom = 1;
                  dx = dy = 0;
                  invalidate();
                  return true;
                }
              });
    }

    void update(Bitmap bitmap) {
      image = bitmap;
      if (bitmap == null) {
        zoom = 1;
        dx = dy = 0;
      }
      invalidate();
    }

    final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

    protected void onDraw(Canvas canvas) {
      if (image == null) return;
      float scale =
          Math.min(getWidth() / (float) image.getWidth(), getHeight() / (float) image.getHeight())
              * zoom;
      float w = scale * image.getWidth(),
          h = scale * image.getHeight(),
          x = Math.max(0, (w - getWidth()) / 2),
          y = Math.max(0, (h - getHeight()) / 2);
      dx = Math.min(x, Math.max(-x, dx));
      dy = Math.min(y, Math.max(-y, dy));
      float left = (getWidth() - w) / 2 + dx, top = (getHeight() - h) / 2 + dy;
      target.set(left, top, left + w, top + h);
      canvas.drawBitmap(image, null, target, paint);
    }

    @Override
    public boolean performClick() {
      super.performClick();
      var tap = pendingTap;
      pendingTap = null;
      if (playing && allow("input")) {
        if (tap == null) key("click");
        else control(tap);
      }
      return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
      getParent().requestDisallowInterceptTouchEvent(true);
      scale.onTouchEvent(e);
      touch.onTouchEvent(e);
      if (e.getActionMasked() == MotionEvent.ACTION_MOVE
          && zoom > 1
          && e.getPointerCount() == 1
          && !scale.isInProgress()) {
        dx += e.getX() - lastX;
        dy += e.getY() - lastY;
        invalidate();
      }
      lastX = e.getX();
      lastY = e.getY();
      return true;
    }
  }

  private final class Trackpad extends TextView {
    Trackpad() {
      super(Remote.this);
    }

    @Override
    public boolean performClick() {
      super.performClick();
      key("click");
      return true;
    }

    float x, y, sum, moveX, moveY, wheel;
    long start;
    boolean multi;
    final Runnable flush =
        () -> {
          if (moveX != 0 || moveY != 0)
            control(object("action", "move", "x", Math.round(moveX), "y", Math.round(moveY)));
          moveX = moveY = 0;
        };

    @Override
    public boolean onTouchEvent(MotionEvent event) {
      getParent().requestDisallowInterceptTouchEvent(true);
      float px = event.getX(), py = event.getY();
      int action = event.getActionMasked();
      if (action == MotionEvent.ACTION_DOWN) {
        start = event.getEventTime();
        sum = wheel = 0;
        multi = false;
      }
      if (action == MotionEvent.ACTION_POINTER_DOWN) multi = true;
      if (action == MotionEvent.ACTION_MOVE) {
        float a = px - x, b = py - y;
        sum += Math.abs(a) + Math.abs(b);
        if (multi) {
          wheel += b;
          if (Math.abs(wheel) > dp(14)) {
            control(object("action", "scroll", "y", wheel > 0 ? -1 : 1));
            wheel = 0;
          }
        } else {
          moveX += a;
          moveY += b;
          if (!ui.hasCallbacks(flush)) ui.postDelayed(flush, 38);
        }
      }
      if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
        ui.removeCallbacks(flush);
        if (action == MotionEvent.ACTION_UP) {
          flush.run();
          if (sum < dp(9) && event.getEventTime() - start < 450) {
            if (multi) key("context");
            else performClick();
          }
        }
        moveX = moveY = 0;
      }
      x = px;
      y = py;
      return true;
    }
  }
}
