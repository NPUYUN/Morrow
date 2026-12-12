package cn.morrow.consumer;

import android.os.Bundle;
import android.content.Intent;
import androidx.activity.OnBackPressedCallback;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override public void onCreate(Bundle state) {
        registerPlugin(MorrowNativePlugin.class);
        super.onCreate(state);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                bridge.triggerWindowJSEvent("morrow:native-back", "{}");
            }
        });
    }
    @Override public void onResume() {
        super.onResume();
        if (bridge != null) bridge.triggerWindowJSEvent("morrow:native-resume", "{}");
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (bridge != null && intent.getData() != null && "morrow".equals(intent.getData().getScheme()) && "payment-return".equals(intent.getData().getHost()))
            bridge.triggerWindowJSEvent("morrow:native-resume", "{}");
    }
}
