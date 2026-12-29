package com.umer.deskpilot;

import android.app.Application;

public final class DeskPilotApp extends Application {
  private static volatile DeskPilotApp app;

  @Override
  public void onCreate() {
    super.onCreate();
    app = this;
  }

  static DeskPilotApp instance() {
    return app;
  }
}
