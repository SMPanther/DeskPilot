package com.umer.deskpilot;

import static org.junit.Assert.*;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import javax.net.ssl.SSLException;
import okhttp3.*;
import org.junit.*;

public class ProtocolTest {
  static final String example =
      "deskpilot://pair?ip=192.168.1.44&port=47931&pin="
          + "d".repeat(64)
          + "&key="
          + "0".repeat(64);

  @Test
  public void validPrivateNetworks() throws Exception {
    for (String ip : new String[] {"192.168.1.44", "10.4.1.2", "172.31.4.8", "100.105.62.3"})
      assertEquals(ip, PilotClient.Invitation.parse(example.replace("192.168.1.44", ip)).ip());
  }

  @Test
  public void internetInvite() throws Exception {
    String peer = "a".repeat(64);
    String local = example.replace("192.168.1.44", "127.0.0.1");
    assertEquals(peer, PilotClient.Invitation.parse(local + "&peer=" + peer).peer());
    assertThrows(IOException.class, () -> PilotClient.Invitation.parse(example + "&peer=" + peer));
    assertThrows(IOException.class, () -> PilotClient.Invitation.parse(local + "&peer=no"));
  }

  @Test
  public void invalidInputs() {
    for (String issue :
        new String[] {
          example.replace("192.168.1.44", "example.org"),
          example.replace("192.168.1.44", "192.168.1.500"),
          example + "0",
          example.replace("47931", "0"),
          example.replace("deskpilot", "http"),
          example + "&port=50000"
        }) assertThrows(Exception.class, () -> PilotClient.Invitation.parse(issue));
  }

  @Test
  public void filePaths() throws Exception {
    assertEquals("Trip/July", BlinkDrop.folder("Trip/July"));
    for (String path : new String[] {"a/../b", "..", "a//b", "a:", "a\\b", "/pictures"})
      assertThrows(IOException.class, () -> BlinkDrop.folder(path));
  }

  @Test
  public void windowsHost() throws Exception {
    Path path = Path.of("../../.work/interop.invite");
    Assume.assumeTrue(Files.exists(path));
    var pairing =
        PilotClient.Invitation.parse(
            new String(Files.readAllBytes(path), java.nio.charset.StandardCharsets.UTF_8));
    assertEquals("127.0.0.1", pairing.ip());
    var other =
        new PilotClient(
            new PilotClient.Invitation(pairing.ip(), pairing.port(), "0".repeat(64), ""));
    var sent = new java.util.concurrent.atomic.AtomicInteger();
    assertThrows(
        SSLException.class,
        () -> other.login(pairing.key(), "Phone", "000000", sent::incrementAndGet));
    assertEquals(0, sent.get());
    other.close();
    var api = new PilotClient(pairing);
    var keys = java.security.KeyPairGenerator.getInstance("EC");
    keys.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
    var pair = keys.generateKeyPair();
    api.requestedKey = java.util.Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    api.login(pairing.key(), "Android integration", "806502", sent::incrementAndGet);
    assertEquals(1, sent.get());
    assertTrue(api.trusted());
    String original = api.token;
    api.post("/end", PilotClient.object());
    api.resume(pair.getPrivate());
    assertNotEquals(original, api.token);
    var state = api.get("/state");
    assertTrue(state.getJSONObject("rights").getBoolean("files"));
    assertFalse(state.getJSONObject("rights").getBoolean("input"));
    var entry = state.getJSONArray("offers").getJSONObject(0);
    byte[] data;
    try (var response = PilotClient.checked(api.call("/files/" + entry.getString("id")))) {
      data = response.body().bytes();
    }
    assertEquals(
        entry.getString("sha256"),
        PilotClient.hex(MessageDigest.getInstance("SHA-256").digest(data)));
    var info =
        PilotClient.object(
            "name",
            "phone.bin",
            "folder",
            "",
            "bytes",
            data.length,
            "sha256",
            entry.getString("sha256"));
    var status = api.post("/uploads", info);
    int offset = 0;
    while (!status.getBoolean("done")) {
      int size = Math.min(1048576, data.length - offset);
      status =
          api.send(
              "/uploads/" + status.getString("id") + "?offset=" + offset,
              RequestBody.create(data, PilotClient.BINARY, offset, size));
      offset += size;
      assertEquals(offset, status.getLong("next"));
    }
    assertEquals(offset, data.length);
    api.post("/note", PilotClient.object("text", "Android finished"));
    api.close();
  }
}
