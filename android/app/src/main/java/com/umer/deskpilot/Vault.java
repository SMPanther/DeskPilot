package com.umer.deskpilot;

import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

final class Vault {
  private static final String KEY = "deskpilot_session_v1";

  private static SecretKey key() throws Exception {
    KeyStore store = KeyStore.getInstance("AndroidKeyStore");
    store.load(null);
    if (store.containsAlias(KEY)) return (SecretKey) store.getKey(KEY, null);
    KeyGenerator generator =
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
    generator.init(
        new KeyGenParameterSpec.Builder(
                KEY, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build());
    return generator.generateKey();
  }

  static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("private_session", Context.MODE_PRIVATE);
  }

  static void clear(Context c) {
    prefs(c).edit().remove("session").remove("iv").apply();
  }

  static void save(Context c, PilotClient api) throws Exception {
    var input =
        PilotClient.object(
            "ip",
            api.ip,
            "port",
            api.port,
            "pin",
            api.pin,
            "token",
            api.token,
            "name",
            api.name,
            "expires",
            api.expires);
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.ENCRYPT_MODE, key());
    byte[] data = cipher.doFinal(input.toString().getBytes(StandardCharsets.UTF_8));
    prefs(c)
        .edit()
        .putString("session", Base64.encodeToString(data, Base64.NO_WRAP))
        .putString("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
        .apply();
  }

  static PilotClient open(Context c) {
    try {
      var prefs = prefs(c);
      if (!prefs.contains("session")) return null;
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(
          Cipher.DECRYPT_MODE,
          key(),
          new GCMParameterSpec(128, Base64.decode(prefs.getString("iv", ""), Base64.NO_WRAP)));
      var saved =
          new JSONObject(
              new String(
                  cipher.doFinal(Base64.decode(prefs.getString("session", ""), Base64.NO_WRAP)),
                  StandardCharsets.UTF_8));
      if (System.currentTimeMillis() >= saved.getLong("expires")) {
        clear(c);
        return null;
      }
      var api =
          new PilotClient(
              new PilotClient.Invitation(
                  saved.getString("ip"), saved.getInt("port"), saved.getString("pin"), ""));
      api.token = saved.getString("token");
      api.name = saved.getString("name");
      api.expires = saved.getLong("expires");
      return api;
    } catch (Exception e) {
      clear(c);
      return null;
    }
  }
}
