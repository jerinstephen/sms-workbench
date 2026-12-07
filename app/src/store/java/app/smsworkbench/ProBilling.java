package app.smsworkbench;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.widget.Toast;
import com.android.billingclient.api.*;
import java.util.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

final class ProBilling implements PurchasesUpdatedListener {
    static final String PRODUCT = "workbench_pro";
    private final Activity host;
    private final BillingClient client;

    private ProBilling(Activity host) {
        this.host = host;
        client = BillingClient.newBuilder(host).enableAutoServiceReconnection()
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .setListener(this).build();
    }
    static boolean enabled(Activity h) {
        return h.getSharedPreferences("play_entitlement",0).getLong("until",0)>System.currentTimeMillis();
    }
    static void show(Activity h) {
        if (BuildConfig.PRO_VERIFY_URL.isEmpty()) {
            new AlertDialog.Builder(h).setTitle("Workbench Pro").setMessage("Subscriptions are unavailable in this build. Your records and basic finance tools remain available.")
                .setPositiveButton("Close",null).show();
            return;
        }
        var billing = new ProBilling(h);
        billing.client.startConnection(new BillingClientStateListener() {
            public void onBillingServiceDisconnected() {}
            public void onBillingSetupFinished(BillingResult result) {
                if (result.getResponseCode()!=BillingClient.BillingResponseCode.OK) billing.finish("Google Play is unavailable.");
                else h.runOnUiThread(billing::options);
            }
        });
    }
    private void options() {
        if (host.isDestroyed()) {client.endConnection(); return;}
        new AlertDialog.Builder(host).setTitle(enabled(host) ? "Workbench Pro · Active" : "Workbench Pro")
            .setItems(new String[]{"View Subscription Offer","Restore Purchases","Manage or Cancel Subscription"}, (d,i)->{
                if (i==0) offer();
                else if (i==1) client.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.SUBS).build(),this::onPurchasesUpdated);
                else {
                    client.endConnection();
                    host.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://play.google.com/store/account/subscriptions?sku="+PRODUCT+"&package="+host.getPackageName())));
                }
            }).setOnCancelListener(d->client.endConnection()).show();
    }
    private void offer() {
        var item=QueryProductDetailsParams.Product.newBuilder().setProductId(PRODUCT).setProductType(BillingClient.ProductType.SUBS).build();
        client.queryProductDetailsAsync(QueryProductDetailsParams.newBuilder().setProductList(Collections.singletonList(item)).build(),(result,data)->{
            if (result.getResponseCode() != BillingClient.BillingResponseCode.OK || data == null) {
                finish("Google Play Product Details Unavailable.");
                return;
            }
            for (var product:data.getProductDetailsList()) {
                var offers=product.getSubscriptionOfferDetails();
                if (offers==null) continue;
                for (var offer:offers) {
                    if (!"india-monthly".equals(offer.getBasePlanId()) || !"first-month".equals(offer.getOfferId())) continue;
                    var phases=offer.getPricingPhases().getPricingPhaseList();
                    if (phases.size()!=2 || phases.get(0).getPriceAmountMicros()!=0 || !"P1M".equals(phases.get(0).getBillingPeriod())
                        || !"P1M".equals(phases.get(1).getBillingPeriod()) || phases.get(1).getPriceAmountMicros()!=50000000
                        || !"INR".equals(phases.get(1).getPriceCurrencyCode())) continue;
                    host.runOnUiThread(()->new AlertDialog.Builder(host).setTitle("One Month Free")
                        .setMessage("Automated spending review. Then "+phases.get(1).getFormattedPrice()+" per month, renewing automatically. Cancel in Google Play → Payments & subscriptions before renewal to avoid a charge.")
                        .setNegativeButton("Later",(d,w)->client.endConnection()).setOnCancelListener(d->client.endConnection())
                        .setPositiveButton("Continue to Google Play",(d,w)->{
                            var detail=BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(product).setOfferToken(offer.getOfferToken()).build();
                            var launch=client.launchBillingFlow(host,BillingFlowParams.newBuilder().setProductDetailsParamsList(Collections.singletonList(detail)).build());
                            if (launch.getResponseCode()!=0) finish("Checkout unavailable.");
                        }).show());
                    return;
                }
            }
            finish("No eligible introductory offer is available.");
        });
    }
    public void onPurchasesUpdated(BillingResult result,List<Purchase> purchases) {
        if (result.getResponseCode()!=0) {finish("Purchase was not completed.");return;}
        if (purchases!=null) for (var purchase:purchases) {
            if (!purchase.getProducts().contains(PRODUCT)) continue;
            if (purchase.getPurchaseState()!=Purchase.PurchaseState.PURCHASED) {finish("Payment pending.");return;}
            if (!AppTasks.execute(() -> verify(purchase))) finish("Verification busy. Please retry."); return;
        }
        host.getSharedPreferences("play_entitlement",0).edit().remove("until").apply();
        finish("No active subscription found.");
    }
    private void verify(Purchase p) {
        HttpsURLConnection c=null;
        try {
            c=(HttpsURLConnection)new URL(BuildConfig.PRO_VERIFY_URL).openConnection();
            c.setInstanceFollowRedirects(false); c.setConnectTimeout(10000); c.setReadTimeout(10000);
            c.setRequestMethod("POST"); c.setDoOutput(true); c.setRequestProperty("Content-Type","application/json");
            try(var out=c.getOutputStream()){out.write(new JSONObject().put("token",p.getPurchaseToken()).toString().getBytes(StandardCharsets.UTF_8));}
            if(c.getResponseCode()!=200) throw new java.io.IOException();
            long until;
            try(var reader=new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream(),StandardCharsets.UTF_8))) {
                until=new JSONObject(reader.readLine()).getLong("until");
            }
            host.getSharedPreferences("play_entitlement",0).edit().putLong("until",Math.min(until,System.currentTimeMillis()+86400000L)).apply();
            finish(until>System.currentTimeMillis() ? "Pro Restored." : "Subscription Expired.");
        } catch(Exception e){finish("Verification Unavailable. Retry Restore Purchases.");}
        finally{if(c!=null)c.disconnect();}
    }
    private void finish(String message){host.runOnUiThread(()->{client.endConnection(); if(!host.isDestroyed()) Toast.makeText(host,message,Toast.LENGTH_LONG).show();});}
}
