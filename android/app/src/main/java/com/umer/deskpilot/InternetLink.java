package com.umer.deskpilot;

import java.io.IOException;
import java.nio.ByteBuffer;

// The loopback socket carries only pinned HTTPS to the peer in the invitation.
final class InternetLink implements AutoCloseable {
  private long handle;

  private static native boolean configure(android.app.Application app);

  private static native long open(long a, long b, long c, long d);

  private static native void stop(long handle);

  static {
    System.loadLibrary("deskpilot_link");
    if (!configure(DeskPilotApp.instance())) {
      throw new UnsatisfiedLinkError("Could not initialize network settings");
    }
  }

  synchronized int port(String peer) throws IOException {
    if (handle == 0) {
      if (!peer.matches("[0-9a-f]{64}")) throw new IOException("Bad PC address");
      ByteBuffer bytes = ByteBuffer.allocate(32);
      for (int i = 0; i < 64; i += 2)
        bytes.put((byte) Integer.parseInt(peer.substring(i, i + 2), 16));
      bytes.rewind();
      handle = open(bytes.getLong(), bytes.getLong(), bytes.getLong(), bytes.getLong());
      if (handle == 0) throw new IOException("Internet mode unavailable");
    }
    return (int) (handle & 65535L);
  }

  public synchronized void close() {
    if (handle != 0) {
      stop(handle);
      handle = 0;
    }
  }
}
