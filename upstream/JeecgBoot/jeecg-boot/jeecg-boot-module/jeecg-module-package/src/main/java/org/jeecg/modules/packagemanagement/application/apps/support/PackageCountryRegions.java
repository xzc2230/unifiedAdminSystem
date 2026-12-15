package org.jeecg.modules.packagemanagement.application.apps.support;

import com.alibaba.fastjson2.JSONObject;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Country identifiers shared by legacy protocols, risk checks and administrative writes. */
public final class PackageCountryRegions {
    private static final Map<String, String> ALIASES;
    private static final Map<String, String> LABELS;
    private static final Map<String, String> LOG_COUNTRY_LABELS;
    private static final Map<String, String> LOG_ENGLISH_COUNTRY_CODES;
    static {
        try (InputStream input = PackageCountryRegions.class.getResourceAsStream("/package-country-regions.json")) {
            if (input == null) throw new IllegalStateException("Missing country region mapping");
            JSONObject data = JSONObject.parseObject(new String(input.readAllBytes(), StandardCharsets.UTF_8));
            Map<String, String> aliases = new HashMap<>();
            data.getJSONObject("aliases").forEach((key, value) -> aliases.put(key, value.toString()));
            Map<String, String> labels = new HashMap<>();
            data.getJSONArray("regions").forEach(item -> {
                JSONObject row = (JSONObject) item;
                labels.put(row.getString("value"), row.getString("label"));
            });
            ALIASES = Collections.unmodifiableMap(aliases);
            LABELS = Collections.unmodifiableMap(labels);
        } catch (Exception error) { throw new ExceptionInInitializerError(error); }

        Map<String, String> logLabels = new HashMap<>(LABELS);
        Map<String, String> englishCodes = new HashMap<>(Map.of(
                "united states of america", "us",
                "czech republic", "cz",
                "hong kong", "hk",
                "macao", "mo",
                "macau", "mo",
                "republic of korea", "kr",
                "russian federation", "ru",
                "turkey", "tr",
                "viet nam", "vn"));
        for (String region : Locale.getISOCountries()) {
            Locale country = new Locale.Builder().setRegion(region).build();
            String code = region.toLowerCase(Locale.ROOT);
            String chineseName = country.getDisplayCountry(Locale.SIMPLIFIED_CHINESE);
            String englishName = country.getDisplayCountry(Locale.ENGLISH);
            if (!chineseName.isBlank() && !chineseName.equalsIgnoreCase(region) && !chineseName.equals(englishName)) {
                logLabels.putIfAbsent(code, chineseName);
            }
            if (!englishName.isBlank() && !englishName.equalsIgnoreCase(region)) {
                englishCodes.putIfAbsent(englishName.toLowerCase(Locale.ROOT), code);
            }
        }
        LOG_COUNTRY_LABELS = Map.copyOf(logLabels);
        LOG_ENGLISH_COUNTRY_CODES = Map.copyOf(englishCodes);
    }
    private PackageCountryRegions() {}
    /** Display a stored request IP with the shared country labels. */
    public static String displayReqIp(String reqIp) {
        return displayReqIp(reqIp, LABELS);
    }

    /** Translate historical English names through their country codes when the dictionary has no direct entry. */
    public static String displayReqIp(String reqIp, Map<String, String> labels) {
        if (reqIp == null || reqIp.length() < 3 || reqIp.charAt(0) != '(') return reqIp;
        int end = reqIp.indexOf(')');
        if (end < 1) return reqIp;
        String prefix = reqIp.substring(1, end).trim().toLowerCase(Locale.ROOT);
        if (prefix.isEmpty()) return reqIp;
        Map<String, String> dictionary = labels == null ? Map.of() : labels;
        String label = dictionary.get(prefix);
        if (label == null || label.isBlank()) {
            String countryCode = LOG_ENGLISH_COUNTRY_CODES.get(prefix);
            if (countryCode == null) return reqIp;
            label = dictionary.get(countryCode);
            if (label == null || label.isBlank()) label = LOG_COUNTRY_LABELS.get(countryCode);
        }
        if (label == null || label.isBlank()) return reqIp;
        return "(" + label + ")" + reqIp.substring(end + 1);
    }
    public static String code(String value) {
        if (value == null) return "";
        String raw = value.trim();
        if (ALIASES.containsKey(raw)) return ALIASES.get(raw);
        return raw.matches("(?i)[a-z]{2}") ? raw.toLowerCase(Locale.ROOT) : "";
    }
    public static String normalizeAreas(String areas) {
        if (areas == null) return null;
        Set<String> values = new LinkedHashSet<>();
        for (String raw : areas.split(",")) {
            String code = code(raw);
            // Preserve unknown historical entries for review; never let them match a visitor.
            if (!raw.isBlank()) values.add(code.isEmpty() ? raw.trim() : code);
        }
        return String.join(",", values);
    }
    public static boolean matches(String areas, String country) {
        String code = code(country);
        return !code.isEmpty() && areas != null && Arrays.stream(areas.split(",")).anyMatch(area -> code.equals(code(area)));
    }
    public static String geoCode(Map<String, String> geo) {
        if (geo == null) return "";
        String code = code(geo.get("countryCode"));
        return code.isEmpty() ? code(geo.get("country")) : code;
    }
    /** Old scalar Geo lookup treats blocked providers as US; preserve that policy. */
    public static String accessCode(Map<String, String> geo) {
        return geo != null && "true".equals(geo.get("status")) ? "us" : geoCode(geo);
    }
    /** Prefer a Chinese country name for the provider code while preserving unmapped provider values. */
    public static String requestLogIp(Map<String, String> geo, String ip) {
        String address = ip == null ? "" : ip;
        if (geo == null) return address;
        String countryCode = Objects.toString(geo.get("countryCode"), "").trim();
        String country = LOG_COUNTRY_LABELS.get(countryCode.toLowerCase(Locale.ROOT));
        if (country == null) {
            country = Objects.toString(geo.get("country"), "").trim();
            if (country.isEmpty()) country = countryCode;
        }
        return country.isEmpty() ? address : "(" + country + ")" + address;
    }
    public static String regionalLink(JSONObject links, String country, String fallback) {
        String code = code(country);
        if (code.isEmpty()) return fallback;
        if (links.containsKey(code)) return links.getString(code);
        for (String key : links.keySet()) if (code.equals(code(key))) return links.getString(key);
        return fallback;
    }
}
