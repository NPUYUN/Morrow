package cn.morrow.consumer;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import com.getcapacitor.*;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

@CapacitorPlugin(name = "MorrowNative")
public class MorrowNativePlugin extends Plugin {
    private static final String ALIAS = "morrow.consumer.session.v1";
    private SharedPreferences prefs() { return getContext().getSharedPreferences("session-vault", Context.MODE_PRIVATE); }
    private SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
    @PluginMethod public synchronized void readSession(PluginCall call) {
        JSObject result = new JSObject(); String record = prefs().getString("ciphertext", null);
        if (record == null) { result.put("value", JSObject.NULL); call.resolve(result); return; }
        try {
            String[] parts = record.split(":", -1); if (parts.length != 2) throw new Exception();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)));
            result.put("value", new String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8));
            call.resolve(result);
        } catch (Exception error) {
            prefs().edit().clear().commit(); result.put("value", JSObject.NULL); call.resolve(result);
        }
    }
    @PluginMethod public synchronized void writeSession(PluginCall call) {
        String value = call.getString("value");
        if (value == null || value.length() > 32768) { call.reject("会话数据无效"); return; }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            String record = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":" + Base64.encodeToString(encrypted, Base64.NO_WRAP);
            if (!prefs().edit().putString("ciphertext", record).commit()) throw new Exception();
            call.resolve();
        } catch (Exception error) { call.reject("无法安全保存登录，请重试"); }
    }
    @PluginMethod public synchronized void clearSession(PluginCall call) {
        if (prefs().edit().clear().commit()) call.resolve(); else call.reject("无法清除登录，请重试");
    }
    @PluginMethod public void minimize(PluginCall call) { getActivity().runOnUiThread(() -> { getActivity().moveTaskToBack(true); call.resolve(); }); }
}
