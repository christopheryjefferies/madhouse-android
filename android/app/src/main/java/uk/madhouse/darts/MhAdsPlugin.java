package uk.madhouse.darts;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.google.android.gms.ads.AdError;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.FullScreenContentCallback;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.interstitial.InterstitialAd;
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback;
import com.google.android.ump.ConsentInformation;
import com.google.android.ump.ConsentRequestParameters;
import com.google.android.ump.UserMessagingPlatform;

/**
 * Adverts for Madhouse: one full-screen advert after a finished game. No banners.
 *
 * Contract used by the web app (window.Capacitor, plugin "MhAds"):
 *   consent({unitId})          -> { canRequestAds, privacyOptionsRequired }   Google consent form (UMP), then starts loading an advert
 *   showInterstitial({unitId}) -> { shown }                                    resolves once the advert is closed (shown:false if none was ready)
 *   privacyOptions()           -> { shown }                                    reopens the consent choices, where the law requires them
 *   showBanner / hideBanner    -> do nothing (banners are not used)
 */
@CapacitorPlugin(name = "MhAds")
public class MhAdsPlugin extends Plugin {

    private InterstitialAd ready;
    private boolean loading = false, started = false;
    private String unit = "";

    private ConsentInformation consent() { return UserMessagingPlatform.getConsentInformation(getContext()); }

    @PluginMethod
    public void consent(final PluginCall call) {
        final String id = call.getString("unitId", "");
        if (id != null && id.length() > 0) unit = id;
        getActivity().runOnUiThread(() -> {
            final ConsentInformation ci = consent();
            ci.requestConsentInfoUpdate(getActivity(), new ConsentRequestParameters.Builder().build(),
                () -> UserMessagingPlatform.loadAndShowConsentFormIfRequired(getActivity(), formError -> answer(call)),
                requestError -> answer(call));
        });
    }

    private void answer(PluginCall call) {
        ConsentInformation ci = consent();
        boolean can = ci.canRequestAds();
        if (can) start();
        JSObject o = new JSObject();
        o.put("canRequestAds", can);
        o.put("privacyOptionsRequired",
            ci.getPrivacyOptionsRequirementStatus() == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED);
        call.resolve(o);
    }

    private void start() {
        if (started) { preload(); return; }
        started = true;
        MobileAds.initialize(getContext(), status -> preload());
    }

    private void preload() {
        if (loading || ready != null || unit.length() == 0) return;
        loading = true;
        getActivity().runOnUiThread(() ->
            InterstitialAd.load(getContext(), unit, new AdRequest.Builder().build(), new InterstitialAdLoadCallback() {
                @Override public void onAdLoaded(InterstitialAd ad) { ready = ad; loading = false; }
                @Override public void onAdFailedToLoad(LoadAdError e) { ready = null; loading = false; }
            }));
    }

    @PluginMethod
    public void showInterstitial(final PluginCall call) {
        final InterstitialAd ad = ready;
        if (ad == null || !consent().canRequestAds()) {
            preload();
            JSObject o = new JSObject(); o.put("shown", false); call.resolve(o);   // never make a player wait for an advert
            return;
        }
        ready = null;
        getActivity().runOnUiThread(() -> {
            ad.setFullScreenContentCallback(new FullScreenContentCallback() {
                @Override public void onAdDismissedFullScreenContent() {
                    JSObject o = new JSObject(); o.put("shown", true); call.resolve(o); preload();
                }
                @Override public void onAdFailedToShowFullScreenContent(AdError e) {
                    JSObject o = new JSObject(); o.put("shown", false); call.resolve(o); preload();
                }
            });
            ad.show(getActivity());
        });
    }

    @PluginMethod
    public void privacyOptions(final PluginCall call) {
        getActivity().runOnUiThread(() -> {
            if (consent().getPrivacyOptionsRequirementStatus() != ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED) {
                JSObject o = new JSObject(); o.put("shown", false); call.resolve(o); return;
            }
            UserMessagingPlatform.showPrivacyOptionsForm(getActivity(), formError -> {
                JSObject o = new JSObject(); o.put("shown", true); call.resolve(o);
            });
        });
    }

    @PluginMethod public void showBanner(PluginCall call) { call.resolve(); }
    @PluginMethod public void hideBanner(PluginCall call) { call.resolve(); }
}
