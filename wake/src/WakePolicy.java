package dev.forstnova.quiet;

import java.util.Locale;

/** Applies only to cold component starts that ColorOS would otherwise permit. */
final class WakePolicy {
    enum Kind { START, BIND, PROVIDER, BROADCAST }
    static final long GRACE_MS = 30_000;
    static final int TRANSIENT_BACKGROUND = 8;

    private WakePolicy() {}

    static boolean appPair(int caller, int target) {
        return caller >= 10000 && caller < 20000 && target >= 10000 && target < 20000
                && caller != target;
    }

    // API 37 SERVICE through CACHED_EMPTY, excluding HOME. Unknown states are out of scope.
    static boolean background(int state) {
        return state >= 10 && state <= 19 && state != 14;
    }

    static boolean recentlyVisible(long now, long lastInvisible) {
        // API 37 uses MAX_VALUE while visible and zero for processes that never displayed a UI.
        return lastInvisible > 0 && lastInvisible > now - GRACE_MS;
    }

    static boolean phoneCleanup(Kind kind, String from, String to, String component) {
        return kind == Kind.BIND && from.equals("com.coloros.phonemanager")
                && to.equals("com.ss.android.ugc.aweme")
                && component.equals("com.oplus.phonemanager.appselfclean.service.AppSelfCleanService");
    }

    private static boolean protectedPackage(String pkg) {
        switch (pkg) {
            case "com.android.vending":
            case "com.smartvpn.client":
            case "com.eg.android.AlipayGphone":
            case "com.tencent.soter.soterserver":
            case "com.unionpay":
                return true;
            default:
                return PushApps.PROTECTED.contains(pkg);
        }
    }

    // False positives here leave the ROM's decision intact. Never inspect extras or message content.
    private static boolean deliveryOrHandoff(String value) {
        String s = value.toLowerCase(Locale.ROOT);
        return s.contains("push") || s.contains("firebase") || s.contains("messaging")
                || s.contains("receive_mcs_message") || s.contains("c2dm") || s.contains("gcm.")
                || s.contains("notification") || s.contains("getui") || s.contains("igexin")
                || s.contains("auth") || s.contains("login")
                || s.contains("pay") || s.contains("share") || s.contains("fileprovider")
                || s.contains("documentsprovider") || s.contains("customtabs")
                || s.contains("opensdk") || s.contains("openapi") || s.contains("callback")
                || s.contains("deeplink") || s.contains("billing") || s.contains("credential")
                || s.contains("androidx.browser") || s.startsWith("android.");
    }

    static boolean candidate(String from, String to, String component, String action) {
        return !from.equals(to) && !protectedPackage(from) && !protectedPackage(to)
                && !deliveryOrHandoff(component) && (action == null || !deliveryOrHandoff(action));
    }
}
