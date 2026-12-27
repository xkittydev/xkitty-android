package com.xkitty.vpn;

import android.content.Context;
import android.content.pm.PackageManager;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

final class RoutingPreferences {
    private static final String SETTINGS = "routing";
    private static final String RUSSIAN_DIRECT = "russian_apps_direct";
    private static final String PREFER_TCP = "prefer_https_tcp";

    private RoutingPreferences() {}

    static boolean russianDirect(Context context) {
        return context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).getBoolean(RUSSIAN_DIRECT, true);
    }

    static void setRussianDirect(Context context, boolean enabled) {
        context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).edit().putBoolean(RUSSIAN_DIRECT, enabled).apply();
        TunnelService.routingChanged();
    }

    static boolean preferTcp(Context context) {
        return context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).getBoolean(PREFER_TCP, true);
    }

    static void setPreferTcp(Context context, boolean enabled) {
        context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE).edit().putBoolean(PREFER_TCP, enabled).apply();
        TunnelService.routingChanged();
    }

    static boolean known(Context context, String packageName) {
        return Arrays.asList(context.getResources().getStringArray(R.array.russian_app_packages)).contains(packageName);
    }

    static Set<String> installed(Context context) {
        Set<String> result = new HashSet<>();
        if (!russianDirect(context)) return result;
        PackageManager manager = context.getPackageManager();
        for (String name : context.getResources().getStringArray(R.array.russian_app_packages)) {
            try {
                manager.getApplicationInfo(name, 0);
                result.add(name);
            } catch (PackageManager.NameNotFoundException ignored) {
                // This package isn't installed for the current Android user.
            }
        }
        return result;
    }
}
