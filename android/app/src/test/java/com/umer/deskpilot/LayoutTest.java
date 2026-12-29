package com.umer.deskpilot;

import static org.junit.Assert.*;

import android.graphics.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LayoutTest {
  private void preview(MainActivity activity, String page) throws Exception {
    if (!new java.io.File("../../.work/render-ui").isFile()) return;
    int w = activity.dp(390), h = activity.dp(844);
    View root = activity.root;
    root.measure(
        View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
    root.layout(0, 0, w, h);
    Bitmap image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    root.draw(new Canvas(image));
    try (var file = new java.io.FileOutputStream("../../docs/" + page + ".png")) {
      image.compress(Bitmap.CompressFormat.PNG, 100, file);
    }
    image.recycle();
  }

  @Test
  public void pairingAndPhoneViews() throws Exception {
    try (var controller = Robolectric.buildActivity(MainActivity.class).create().start()) {
      var activity = controller.get();
      assertEquals(View.GONE, activity.nav.getVisibility());
      preview(activity, "android-pair");
      var pc = new PilotClient(new PilotClient.Invitation("127.0.0.1", 47931, "d".repeat(64), ""));
      pc.name = "Studio PC";
      pc.expires = System.currentTimeMillis() + 300000;
      activity.api = pc;
      activity.connected = true;
      activity.state =
          PilotClient.object(
              "available",
              true,
              "stats",
              PilotClient.object(
                  "cpu",
                  20,
                  "ram",
                  32,
                  "disk",
                  30,
                  "total",
                  17179869184L,
                  "available",
                  129384923136L,
                  "down",
                  1408300,
                  "up",
                  93400,
                  "battery",
                  82),
              "rights",
              PilotClient.object("files", true, "notes", true),
              "note",
              "Shared sample",
              "offers",
              new JSONArray()
                  .put(PilotClient.object("name", "Travel guide.pdf", "bytes", 2340492)));
      for (int width : new int[] {320, 412, 740}) {
        for (int index = 0; index < 4; index++) {
          activity.openPage(index);
          var root = activity.root;
          root.measure(
              View.MeasureSpec.makeMeasureSpec(activity.dp(width), View.MeasureSpec.EXACTLY),
              View.MeasureSpec.makeMeasureSpec(
                  activity.dp(width < 600 ? 720 : 360), View.MeasureSpec.EXACTLY));
          root.layout(0, 0, root.getMeasuredWidth(), root.getMeasuredHeight());
          if (width == 412)
            preview(activity, new String[] {"android", "remote", "blinkdrop", "clipboard"}[index]);
          assertTrue(activity.scroll.getHeight() > 0);
          assertEquals(4, activity.nav.getChildCount());
          assertEquals(index, activity.page);
          if (index == 0) assertEquals("20%", activity.measures[0].getText().toString());
          if (index == 1) assertEquals(View.GONE, activity.screen.getVisibility());
          if (index == 2) assertEquals(2, activity.shared.getChildCount());
          if (index == 3) assertEquals("Shared sample", activity.receiveNote.getText().toString());
        }
      }
      assertSame(activity.getApplication(), DeskPilotApp.instance());
      pc.deviceId = "d".repeat(32);
      pc.trustedUntil = System.currentTimeMillis() + 3600000;
      pc.expires = 0;
      activity.openPage(0);
      assertEquals(View.GONE, activity.nav.getVisibility());
      assertEquals("Session ended", activity.indicator.getText().toString());
      assertTrue(pc.trusted());
      pc.expires = System.currentTimeMillis() + 300000;
      activity.openPage(0);
      assertEquals(View.VISIBLE, activity.nav.getVisibility());
      pc.close();
    }
  }
}
