package org.jeecg.modules.packagemanagement.application.store;

import java.util.Locale;
import org.jeecg.modules.packagemanagement.domain.app.AppManager;
import org.jeecg.modules.packagemanagement.domain.store.StoreStatus;
import org.jeecg.modules.packagemanagement.exception.PackageFailure;

public final class StoreListing {
    private StoreListing() {}

    public static void normalize(AppManager app) {
        String platform = normalizePlatform(app.getPlatform());
        app.setPlatform(platform);
        app.setAppleAppId(platform.equals("ios") ? normalizeAppleId(app.getAppleAppId()) : null);
        app.setStoreRegion(platform.equals("ios") ? normalizeRegion(app.getStoreRegion()) : null);
    }

    public static void normalizeNewListing(StoreStatus listing) {
        String platform = normalizePlatform(listing.getPlatform());
        listing.setPlatform(platform);
        boolean ios = platform.equals("ios");
        listing.setAppleAppId(ios ? normalizeAppleId(listing.getAppleAppId()) : null);
        listing.setStoreRegion(ios ? normalizeRegion(listing.getStoreRegion()) : null);
        if (ios || listing.getStoreUrl() == null || listing.getStoreUrl().isBlank()) {
            listing.setStoreUrl(url(platform, listing.getPackageCode(), listing.getAppleAppId(), listing.getStoreRegion()));
        }
    }

    public static String normalizePlatform(String value) {
        String platform = value == null || value.isBlank() ? "android" : value.trim().toLowerCase(Locale.ROOT);
        if (!platform.equals("android") && !platform.equals("ios")) {
            throw new PackageFailure(400, "平台只允许 android 或 ios");
        }
        return platform;
    }

    private static String normalizeAppleId(String value) {
        if (value == null || value.isBlank()) return null;
        String appleId = value.trim();
        if (!appleId.matches("[0-9]+")) throw new PackageFailure(400, "Apple ID 必须是数字");
        return appleId;
    }

    private static String normalizeRegion(String value) {
        String region = value == null || value.isBlank() ? "us" : value.trim().toLowerCase(Locale.ROOT);
        if (!region.matches("[a-z]{2}")) throw new PackageFailure(400, "商店地区必须是两位字母");
        return region;
    }

    public static String url(AppManager app) {
        return url(app.getPlatform(), app.getPackageCode(), app.getAppleAppId(), app.getStoreRegion());
    }

    private static String url(String platform, String packageCode, String appleId, String region) {
        if ("ios".equals(platform)) {
            if (appleId == null || appleId.isBlank()) return null;
            return "https://apps.apple.com/" + region + "/app/id" + appleId;
        }
        return "https://play.google.com/store/apps/details?id=" + packageCode;
    }

    public static boolean identityChanged(AppManager previous, AppManager next) {
        return !previous.getPlatform().equals(next.getPlatform())
                || !previous.getPackageCode().equals(next.getPackageCode())
                || !java.util.Objects.equals(previous.getAppleAppId(), next.getAppleAppId());
    }
}
