package com.umer.deskpilot;

import android.app.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import androidx.core.graphics.PathParser;

abstract class Design extends Activity {
  static final int BG = 0xff0c1220,
      SHEET = 0xff151e30,
      EDGE = 0xff293750,
      BLUE = 0xff4663ea,
      PALE = 0xffa6baff,
      SOFT = 0xffaab9d2,
      WHITE = 0xfff1f5ff,
      MINT = 0xff67e6c1,
      PINK = 0xffffa9b8;
  static final int MATCH = -1, WRAP = -2;
  final Handler ui = new Handler(Looper.getMainLooper());
  LinearLayout root, body, nav;
  ScrollView scroll;
  TextView indicator, headline;

  int dp(float amount) {
    return Math.round(amount * getResources().getDisplayMetrics().density);
  }

  void pad(View v, int x, int y) {
    v.setPadding(dp(x), dp(y), dp(x), dp(y));
  }

  GradientDrawable rounded(int color, float radius) {
    GradientDrawable result = new GradientDrawable();
    result.setColor(color);
    result.setCornerRadius(dp(radius));
    return result;
  }

  LinearLayout.LayoutParams slot(LinearLayout p, int h, int margin) {
    boolean row = p.getOrientation() == LinearLayout.HORIZONTAL;
    var params = new LinearLayout.LayoutParams(row ? 0 : MATCH, h > 0 ? dp(h) : h, row ? 1 : 0);
    if (row) params.setMarginStart(p.getChildCount() > 0 ? dp(7) : 0);
    else params.topMargin = dp(margin);
    return params;
  }

  LinearLayout box(LinearLayout parent, boolean horizontal, int gap) {
    var view = new LinearLayout(this);
    view.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
    if (horizontal) view.setGravity(Gravity.CENTER_VERTICAL);
    if (parent != null) parent.addView(view, slot(parent, WRAP, gap));
    return view;
  }

  LinearLayout line(LinearLayout parent) {
    return box(parent, true, 10);
  }

  LinearLayout card(LinearLayout parent) {
    var view = box(parent, false, 14);
    pad(view, 17, 18);
    GradientDrawable shape = rounded(SHEET, 20);
    shape.setStroke(dp(1), EDGE);
    view.setBackground(shape);
    return view;
  }

  TextView label(LinearLayout p, String value, int size, int color, boolean bold, int gap) {
    TextView v = new TextView(this);
    v.setText(value);
    v.setTextSize(size);
    v.setTextColor(color);
    v.setLineSpacing(dp(2), 1f);
    if (bold) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    if (p != null) p.addView(v, slot(p, WRAP, gap));
    return v;
  }

  TextView title(LinearLayout p, String s) {
    return label(p, s, 19, WHITE, true, 0);
  }

  TextView hint(LinearLayout p, String s) {
    return label(p, s, 14, SOFT, false, 6);
  }

  TextView tag(LinearLayout p, String s) {
    var v = label(p, s, 11, MINT, true, 0);
    v.setLetterSpacing(.13f);
    return v;
  }

  TextView button(LinearLayout p, String text, boolean main, Runnable action) {
    var v = label(null, text, 14, WHITE, true, 0);
    v.setGravity(Gravity.CENTER);
    v.setMinHeight(dp(48));
    pad(v, 6, 9);
    v.setBackground(
        new RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x45ffffff),
            rounded(main ? BLUE : 0xff263653, 12),
            null));
    v.setOnClickListener(x -> action.run());
    v.setFocusable(true);
    p.addView(v, slot(p, WRAP, 12));
    return v;
  }

  TextView button(LinearLayout p, String text, Runnable action) {
    return button(p, text, false, action);
  }

  EditText field(LinearLayout p, String prompt, int max, int lines) {
    EditText v = new EditText(this);
    v.setTextSize(16);
    v.setHint(prompt);
    v.setHintTextColor(SOFT);
    v.setTextColor(WHITE);
    v.setGravity(Gravity.TOP | Gravity.START);
    v.setMinLines(lines);
    v.setMaxLines(Math.max(4, lines + 2));
    v.setFilters(new InputFilter[] {new InputFilter.LengthFilter(max)});
    var shape = rounded(BG, 12);
    shape.setStroke(dp(1), EDGE);
    v.setBackground(shape);
    pad(v, 12, 12);
    if (p != null) p.addView(v, slot(p, WRAP, 12));
    return v;
  }

  void notifyUser(String message) {
    Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
  }

  void ask(String title, String message, String yes, Runnable action) {
    new AlertDialog.Builder(this)
        .setTitle(title)
        .setMessage(message)
        .setPositiveButton(yes, (d, i) -> action.run())
        .setNegativeButton("Cancel", null)
        .show();
  }

  void shell() {
    if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    root = box(null, false, 0);
    root.setBackgroundColor(BG);
    if (Build.VERSION.SDK_INT >= 30)
      root.setOnApplyWindowInsetsListener(
          (v, insets) -> {
            var bars =
                insets.getInsets(
                    WindowInsets.Type.systemBars()
                        | WindowInsets.Type.ime()
                        | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
          });
    var header = box(root, true, 0);
    pad(header, 19, 12);
    ImageView icon = new ImageView(this);
    icon.setImageResource(R.drawable.mark);
    header.addView(icon, dp(34), dp(34));
    var brand = label(header, "DeskPilot", 21, WHITE, true, 0);
    brand.setSingleLine(true);
    indicator = label(null, "Offline", 12, SOFT, true, 0);
    indicator.setSingleLine(true);
    header.addView(indicator);
    scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    scroll.setVerticalScrollBarEnabled(false);
    root.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
    body = box(null, false, 0);
    body.setPadding(dp(18), dp(4), dp(18), dp(32));
    scroll.addView(body, new ScrollView.LayoutParams(MATCH, WRAP));
    nav = box(root, true, 0);
    nav.setBackgroundColor(0xff101928);
    pad(nav, 6, 7);
    setContentView(root);
  }

  static final String[] paths = {
    "M4,10 L12,3 L20,10 V21 H14 V14 H10 V21 H4 Z",
    "M3,4 H21 V17 H3 Z M12,17 V21 M8,21 H16",
    "M3,7 H20 L16,3 M21,17 H4 L8,21 M20,7 L16,11 M4,17 L8,13",
    "M8,5 H5 V21 H19 V5 H16 M8,3 H16 V7 H8 Z M9,12 H15 M9,16 H13"
  };

  abstract void openPage(int index);

  void navigation(int index) {
    nav.removeAllViews();
    String[] labels = {"Home", "Remote", "BlinkDrop", "Text"};
    for (int i = 0; i < 4; i++) {
      final int target = i, color = index == i ? PALE : SOFT;
      var tab = box(nav, false, 0);
      tab.setGravity(Gravity.CENTER);
      pad(tab, 0, 7);
      if (index == i) tab.setBackground(rounded(0xff213353, 15));
      Path path = PathParser.createPathFromPathData(paths[i]);
      View symbol =
          new View(this) {
            final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);

            protected void onDraw(Canvas c) {
              super.onDraw(c);
              pen.setColor(color);
              pen.setStyle(Paint.Style.STROKE);
              pen.setStrokeWidth(1.8f);
              pen.setStrokeCap(Paint.Cap.ROUND);
              pen.setStrokeJoin(Paint.Join.ROUND);
              c.scale(getWidth() / 24f, getHeight() / 24f);
              c.drawPath(path, pen);
            }
          };
      tab.addView(symbol, dp(23), dp(23));
      var text = label(tab, labels[i], 12, color, true, 3);
      text.setGravity(Gravity.CENTER);
      tab.setOnClickListener(v -> openPage(target));
      tab.setFocusable(true);
      tab.setSelected(index == i);
    }
  }

  void illustration(LinearLayout parent) {
    View picture =
        new View(this) {
          final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
          final DashPathEffect dash = new DashPathEffect(new float[] {4, 5}, 0);
          final Path plane =
              PathParser.createPathFromPathData(
                  "M90,82 L151,61 L111,95 Z M114,98 L151,61 L137,115 Z");
          final Path check = PathParser.createPathFromPathData("M211,111 L217,117 L227,105");

          void rect(Canvas c, int color, int x, int y, int w, int h, int r) {
            p.setColor(color);
            c.drawRoundRect(x, y, x + w, y + h, r, r, p);
          }

          protected void onDraw(Canvas c) {
            float scale = Math.min(getWidth() / 300f, getHeight() / 180f);
            c.translate((getWidth() - 300 * scale) / 2, 0);
            c.scale(scale, scale);
            p.setColor(0xff20396a);
            c.drawCircle(150, 90, 84, p);
            p.setColor(MINT);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2);
            p.setPathEffect(dash);
            c.drawArc(33, 17, 270, 156, 180, 185, false, p);
            p.setPathEffect(null);
            p.setStyle(Paint.Style.FILL);
            rect(c, 0xff9fb9ff, 37, 38, 178, 111, 12);
            rect(c, BG, 40, 41, 172, 105, 10);
            rect(c, BLUE, 46, 47, 160, 92, 7);
            rect(c, PALE, 24, 145, 203, 10, 6);
            p.setColor(WHITE);
            c.drawPath(plane, p);
            rect(c, PALE, 186, 57, 66, 110, 13);
            rect(c, BG, 189, 60, 60, 104, 11);
            rect(c, 0xff2c4677, 193, 64, 52, 96, 9);
            p.setColor(MINT);
            c.drawCircle(219, 111, 18, p);
            p.setColor(BG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(4);
            p.setStrokeCap(Paint.Cap.ROUND);
            c.drawPath(check, p);
          }
        };
    parent.addView(picture, slot(parent, 154, 5));
  }
}
