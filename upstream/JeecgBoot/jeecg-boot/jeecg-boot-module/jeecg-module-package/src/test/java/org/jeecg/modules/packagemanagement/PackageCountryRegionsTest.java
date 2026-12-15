package org.jeecg.modules.packagemanagement;

import org.jeecg.modules.packagemanagement.application.apps.support.BlockedProviders;
import org.jeecg.modules.packagemanagement.application.apps.support.PackageCountryRegions;
import com.alibaba.fastjson2.JSONObject;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class PackageCountryRegionsTest {
    @Test void normalizesOldChineseAliasesAndUppercaseCodes() {
        assertEquals("br,ph,sg", PackageCountryRegions.normalizeAreas(" 巴西,BR,菲律賓, SG "));
        assertEquals("ae", PackageCountryRegions.code("阿联酌"));
        assertEquals("", PackageCountryRegions.normalizeAreas(""));
        assertNull(PackageCountryRegions.normalizeAreas(null));
        assertEquals("未识别地区", PackageCountryRegions.normalizeAreas("未识别地区"));
    }
    @Test void membershipIsExactAndUnknownCountriesFailClosed() {
        assertTrue(PackageCountryRegions.matches("BR,菲律宾", "ph"));
        assertTrue(PackageCountryRegions.matches("br,ph", "巴西"));
        assertFalse(PackageCountryRegions.matches("br,ph", "r"));
        assertFalse(PackageCountryRegions.matches("本地", "本地"));
        assertFalse(PackageCountryRegions.matches(null, "br"));
        assertFalse(PackageCountryRegions.matches("", "br"));
    }
    @Test void providerCodeTakesPriorityAndProviderBlockStillActsAsUs() {
        var geo = Map.of("country", "Brazil", "countryCode", "BR", "status", "false");
        assertEquals("br", PackageCountryRegions.accessCode(geo));
        assertEquals("br", PackageCountryRegions.geoCode(geo));
        assertEquals("us", PackageCountryRegions.accessCode(Map.of("countryCode", "br", "status", "true")));
        assertEquals("", PackageCountryRegions.geoCode(Map.of()));
    }
    @Test void requestLogIpUsesTheCountryCodeWithoutChangingAccessDecisions() {
        var geo = Map.of("country", "Brazil", "countryCode", " BR ", "status", "true");
        assertEquals("(巴西)203.0.113.8", PackageCountryRegions.requestLogIp(geo, "203.0.113.8"));
        assertEquals("br", PackageCountryRegions.geoCode(geo));
        assertEquals("us", PackageCountryRegions.accessCode(geo));
        assertTrue(PackageCountryRegions.matches("美国", PackageCountryRegions.accessCode(geo)));
        assertEquals("(巴西)203.0.113.8", PackageCountryRegions.requestLogIp(
                Map.of("countryCode", "br"), "203.0.113.8"));
        assertEquals("(厄瓜多尔)203.0.113.8", PackageCountryRegions.requestLogIp(
                Map.of("country", "Ecuador", "countryCode", "EC"), "203.0.113.8"));
    }

    @Test void requestLogIpKeepsTheOriginalValueWhenTheCodeIsUnknown() {
        assertEquals("(Provider location)203.0.113.8", PackageCountryRegions.requestLogIp(
                Map.of("country", "Provider location", "countryCode", "ZZ"), "203.0.113.8"));
        assertEquals("(ZZ)203.0.113.8", PackageCountryRegions.requestLogIp(
                Map.of("countryCode", "ZZ"), "203.0.113.8"));
        assertEquals("203.0.113.8", PackageCountryRegions.requestLogIp(Map.of(), "203.0.113.8"));
        assertEquals("(本地)", PackageCountryRegions.requestLogIp(
                Map.of("country", "本地", "countryCode", "本地"), null));
    }

    @Test void requestIpTranslatesHistoricalEnglishNamesWithoutAddingWhitelistAliases() {
        assertEquals("(巴西)203.0.113.8", PackageCountryRegions.displayReqIp("( Brazil )203.0.113.8", Map.of()));
        assertEquals("(美国)203.0.113.8", PackageCountryRegions.displayReqIp(
                "(United States of America)203.0.113.8", Map.of()));
        assertEquals("(厄瓜多尔)2001:db8::1", PackageCountryRegions.displayReqIp("(Ecuador)2001:db8::1", Map.of()));
        assertEquals("(字典名称)203.0.113.8", PackageCountryRegions.displayReqIp(
                "(Brazil)203.0.113.8", Map.of("br", "字典名称")));
        assertEquals("(Provider location)203.0.113.8", PackageCountryRegions.displayReqIp(
                "(Provider location)203.0.113.8", Map.of()));
        assertFalse(PackageCountryRegions.matches("br", "Brazil"));
    }
    @Test void requestIpShowsKnownCountryCodesInChinese() {
        assertEquals("(巴西)203.0.113.8", PackageCountryRegions.displayReqIp("(br)203.0.113.8"));
        assertEquals("(美国)1.1.1.1", PackageCountryRegions.displayReqIp("(US)1.1.1.1"));
        assertEquals("(zz)1.1.1.1", PackageCountryRegions.displayReqIp("(zz)1.1.1.1"));
        assertEquals("(中国)1.1.1.1", PackageCountryRegions.displayReqIp("(中国)1.1.1.1"));
        assertEquals("203.0.113.8", PackageCountryRegions.displayReqIp("203.0.113.8"));
        assertNull(PackageCountryRegions.displayReqIp(null));
        assertEquals("(厄瓜多尔)181.198.79.6", PackageCountryRegions.displayReqIp("(Ecuador)181.198.79.6", Map.of("ecuador", "厄瓜多尔")));
        assertEquals("(测试国)1.1.1.1", PackageCountryRegions.displayReqIp("(zz)1.1.1.1", Map.of("zz", "测试国")));
        assertEquals("(br)1.1.1.1", PackageCountryRegions.displayReqIp("(br)1.1.1.1", Map.of()));
        assertEquals("(美国)1.1.1.1", PackageCountryRegions.displayReqIp("(US)1.1.1.1", Map.of("us", "美国")));
    }
    @Test void countryCodeLinkWinsOverLegacyAliasesAndUnmatchedLinkUsesDefault() {
        JSONObject links = JSONObject.of("巴西", "old", "br", "new", "PH", "philippines");
        assertEquals("new", PackageCountryRegions.regionalLink(links,"BR","default"));
        assertEquals("philippines", PackageCountryRegions.regionalLink(links,"ph","default"));
        assertEquals("default", PackageCountryRegions.regionalLink(links,"sg","default"));
    }
    @Test void providerSelectionMatchesOnlyChosenCarriers() {
        assertEquals("google,facebook", BlockedProviders.detect("AS32934 Facebook, Inc.", "Google LLC", "local"));
        assertEquals("apple", BlockedProviders.detect("Apple Inc", "local", "local"));
        assertEquals("meta", BlockedProviders.detect("AS32934", "Meta Platforms, Inc.", "local"));
        assertEquals("tiktok", BlockedProviders.detect("AS138699 ByteDance", "TikTok Pte. Ltd.", "local"));
        assertEquals("", BlockedProviders.detect("AS1 Amazon", "Amazon.com", "Amazon"));
        assertEquals("google,apple,meta,facebook,tiktok", BlockedProviders.normalize("tiktok,amazon,google,unknown,apple,meta,facebook"));
        assertNull(BlockedProviders.normalize(null));
        assertEquals("", BlockedProviders.hit("apple", "google"));
        assertEquals("google", BlockedProviders.hit("google,apple", "google"));
        assertEquals("", BlockedProviders.hit("amazon", "amazon"));
    }
}
