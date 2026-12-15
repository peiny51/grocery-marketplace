package com.marketplace.mobile;

import android.webkit.CookieManager;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    /** Persists WebView cookies before Android can reclaim the backgrounded storefront. */
    @Override
    public void onStop() {
        super.onStop();
        CookieManager.getInstance().flush();
    }
}
