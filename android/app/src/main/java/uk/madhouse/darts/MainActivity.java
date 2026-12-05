package uk.madhouse.darts;

import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.WebView;
import androidx.activity.OnBackPressedCallback;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {

    @Override
    public void onCreate(Bundle savedInstanceState) {
        // Native dart detection (AI chip where it helps); must be registered before the bridge starts.
        registerPlugin(MhVisionPlugin.class);
        registerPlugin(MhBillingPlugin.class);   // Google Play Billing for the one-off "remove ads" purchase
        registerPlugin(MhAdsPlugin.class);       // adverts after a finished game, and the consent form
        super.onCreate(savedInstanceState);

        // Ignore the phone's font-size setting so every Madhouse screen fits as designed.
        if (bridge != null && bridge.getWebView() != null) {
            bridge.getWebView().getSettings().setTextZoom(100);
        }

        // Keep the screen awake while Madhouse is open (scoring, camera, games in progress).
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // Android back button / gesture: let Madhouse handle it (close a pop-up, press the
        // screen's own Back button). If Madhouse has nothing to go back to, tuck the app away
        // rather than closing it, so a game in progress is kept.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                WebView wv = (bridge != null) ? bridge.getWebView() : null;
                if (wv == null) {
                    moveTaskToBack(true);
                    return;
                }
                wv.evaluateJavascript(
                    "(function(){try{if(!window.mhBack)return 'page';return !!window.mhBack();}catch(e){return false;}})()",
                    value -> {
                        if ("true".equals(value)) return;
                        // on another page (such as the privacy policy): go back to Madhouse
                        if ("\"page\"".equals(value) && wv.canGoBack()) { wv.goBack(); return; }
                        moveTaskToBack(true);
                    }
                );
            }
        });
    }
}
