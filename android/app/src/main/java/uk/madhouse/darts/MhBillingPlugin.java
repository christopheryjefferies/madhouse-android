package uk.madhouse.darts;

import android.content.pm.PackageManager;
import android.os.Build;
import com.android.billingclient.api.AcknowledgePurchaseParams;
import com.android.billingclient.api.BillingClient;
import com.android.billingclient.api.BillingClientStateListener;
import com.android.billingclient.api.BillingFlowParams;
import com.android.billingclient.api.BillingResult;
import com.android.billingclient.api.PendingPurchasesParams;
import com.android.billingclient.api.ProductDetails;
import com.android.billingclient.api.Purchase;
import com.android.billingclient.api.PurchasesUpdatedListener;
import com.android.billingclient.api.QueryProductDetailsParams;
import com.android.billingclient.api.QueryPurchasesParams;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.util.Collections;
import java.util.List;

/**
 * Google Play Billing for the one-off "Madhouse Pro" purchase that removes adverts (a non-consumable in-app product).
 *
 * Contract used by the web app (window.Capacitor, plugin "MhBilling"):
 *   queryPurchases({productId}) -> { owned, available, price }
 *   purchase({productId})       -> { owned, available }
 *
 * "available" is true only when the app was installed from Google Play and Play Billing connected.
 * A copy sideloaded from the website's APK reports available:false, and the web app never locks it.
 */
@CapacitorPlugin(name = "MhBilling")
public class MhBillingPlugin extends Plugin implements PurchasesUpdatedListener {

    private BillingClient client;
    private PluginCall pendingPurchase;
    private String pendingProduct;

    private boolean installedFromPlay() {
        try {
            String pkg = getContext().getPackageName();
            PackageManager pm = getContext().getPackageManager();
            String installer;
            if (Build.VERSION.SDK_INT >= 30) installer = pm.getInstallSourceInfo(pkg).getInstallingPackageName();
            else installer = pm.getInstallerPackageName(pkg);
            return "com.android.vending".equals(installer);
        } catch (Exception e) {
            return false;
        }
    }

    /** Connects (or reuses the connection), then runs the task. ok=false if billing can't be used. */
    private void withClient(final java.util.function.Consumer<Boolean> task) {
        if (client != null && client.isReady()) { task.accept(true); return; }
        client = BillingClient.newBuilder(getContext())
            .setListener(this)
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .build();
        client.startConnection(new BillingClientStateListener() {
            @Override public void onBillingSetupFinished(BillingResult r) {
                task.accept(r.getResponseCode() == BillingClient.BillingResponseCode.OK);
            }
            @Override public void onBillingServiceDisconnected() { /* reconnects on the next call */ }
        });
    }

    private boolean ownsProduct(List<Purchase> list, String productId, boolean ack) {
        boolean owned = false;
        if (list == null) return false;
        for (Purchase p : list) {
            if (p.getProducts().contains(productId) && p.getPurchaseState() == Purchase.PurchaseState.PURCHASED) {
                owned = true;
                // Google refunds a purchase that is not acknowledged within three days.
                if (ack && !p.isAcknowledged()) {
                    client.acknowledgePurchase(
                        AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.getPurchaseToken()).build(),
                        new com.android.billingclient.api.AcknowledgePurchaseResponseListener() {
                            @Override public void onAcknowledgePurchaseResponse(BillingResult r) { }
                        });
                }
            }
        }
        return owned;
    }

    @PluginMethod
    public void queryPurchases(final PluginCall call) {
        final String productId = call.getString("productId", "");
        if (!installedFromPlay()) { JSObject o = new JSObject(); o.put("owned", false); o.put("available", false); call.resolve(o); return; }
        withClient(new java.util.function.Consumer<Boolean>() {
            @Override public void accept(Boolean ok) {
                if (!ok) { call.reject("Billing unavailable"); return; }
                client.queryPurchasesAsync(
                    QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build(),
                    (result, list) -> {
                        if (result.getResponseCode() != BillingClient.BillingResponseCode.OK) { call.reject("Couldn't check purchases"); return; }
                        final boolean owned = ownsProduct(list, productId, true);
                        // price for the button, if the product exists
                        QueryProductDetailsParams q = QueryProductDetailsParams.newBuilder().setProductList(Collections.singletonList(
                            QueryProductDetailsParams.Product.newBuilder().setProductId(productId).setProductType(BillingClient.ProductType.INAPP).build())).build();
                        client.queryProductDetailsAsync(q, (r2, res2) -> {
                            final List<ProductDetails> details = res2 == null ? null : res2.getProductDetailsList();
                            JSObject o = new JSObject();
                            o.put("owned", owned);
                            o.put("available", true);
                            if (r2.getResponseCode() == BillingClient.BillingResponseCode.OK && details != null && !details.isEmpty()
                                && details.get(0).getOneTimePurchaseOfferDetails() != null) {
                                o.put("price", details.get(0).getOneTimePurchaseOfferDetails().getFormattedPrice());
                            }
                            call.resolve(o);
                        });
                    });
            }
        });
    }

    @PluginMethod
    public void purchase(final PluginCall call) {
        final String productId = call.getString("productId", "");
        if (!installedFromPlay()) { call.reject("Not installed from Google Play"); return; }
        withClient(new java.util.function.Consumer<Boolean>() {
            @Override public void accept(Boolean ok) {
                if (!ok) { call.reject("Billing unavailable"); return; }
                QueryProductDetailsParams q = QueryProductDetailsParams.newBuilder().setProductList(Collections.singletonList(
                    QueryProductDetailsParams.Product.newBuilder().setProductId(productId).setProductType(BillingClient.ProductType.INAPP).build())).build();
                client.queryProductDetailsAsync(q, (r, res) -> {
                    final List<ProductDetails> details = res == null ? null : res.getProductDetailsList();
                    if (r.getResponseCode() != BillingClient.BillingResponseCode.OK || details == null || details.isEmpty()) {
                        call.reject("Product not found"); return;
                    }
                    pendingPurchase = call;
                    pendingProduct = productId;
                    final ProductDetails pd = details.get(0);
                    getActivity().runOnUiThread(() -> {
                        BillingFlowParams fp = BillingFlowParams.newBuilder().setProductDetailsParamsList(Collections.singletonList(
                            BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(pd).build())).build();
                        BillingResult lr = client.launchBillingFlow(getActivity(), fp);
                        if (lr.getResponseCode() != BillingClient.BillingResponseCode.OK) {
                            PluginCall c = pendingPurchase; pendingPurchase = null;
                            if (c != null) c.reject("Couldn't start the purchase");
                        }
                    });
                });
            }
        });
    }

    @Override
    public void onPurchasesUpdated(BillingResult result, List<Purchase> purchases) {
        PluginCall c = pendingPurchase; pendingPurchase = null;
        if (c == null) return;
        JSObject o = new JSObject();
        o.put("available", true);
        if (result.getResponseCode() == BillingClient.BillingResponseCode.OK) {
            o.put("owned", ownsProduct(purchases, pendingProduct, true));
        } else if (result.getResponseCode() == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) {
            o.put("owned", true);
        } else {
            o.put("owned", false);   // cancelled or failed
        }
        c.resolve(o);
    }
}
