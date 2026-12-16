package org.jeecg.modules.packagemanagement;

import org.junit.jupiter.api.Test;
import org.jeecg.modules.packagemanagement.application.port.HttpPort;
import org.jeecg.modules.packagemanagement.application.port.MailPort;
import org.jeecg.modules.packagemanagement.application.port.StoreProbePort;
import org.jeecg.modules.packagemanagement.application.store.impl.StoreStatusServiceImpl;
import org.jeecg.modules.packagemanagement.config.PackageManagementProperties;
import org.jeecg.modules.packagemanagement.domain.app.AppManager;
import org.jeecg.modules.packagemanagement.domain.store.StoreStatus;
import org.jeecg.modules.packagemanagement.infrastructure.persistence.mapper.AppManagerMapper;
import org.jeecg.modules.packagemanagement.infrastructure.persistence.mapper.StoreStatusMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StoreProbeTest {

    @Test
    void rejectedProbeResultDoesNotSendDelistingEmail() {
        var mapper = mock(StoreStatusMapper.class);
        var http = mock(HttpPort.class);
        var mail = mock(MailPort.class);
        var service = new StoreStatusServiceImpl();
        PackageBusinessTest.captureDelistMail(service);
        PackageBusinessTest.inject(service, "storeStatusMapper", mapper);
        PackageBusinessTest.inject(service, "http", http);
        PackageBusinessTest.inject(service, "mail", mail);
        PackageBusinessTest.inject(service, "settings", new PackageManagementProperties());
        var ios = new StoreStatus();
        ios.setId(9L);
        ios.setStatus(1);
        ios.setPlatform("ios");
        ios.setAppleAppId("123456");
        ios.setStoreRegion("cn");
        when(mapper.selectStoreStatusList(any())).thenReturn(List.of(ios));
        when(http.exchange(eq("GET"), anyString(), isNull(), anyMap()))
                .thenReturn(new HttpPort.Reply(200, "{\"resultCount\":0}"));

        service.getStatus("ios");

        verify(mapper).updateStoreProbeResult(same(ios), argThat(result -> result.getStatus() == 2));
        verifyNoInteractions(mail);
    }

    @Test
    void iosLookupResultCountDecidesListingAndNetworkFailureKeepsStatus() {
        var mapper = mock(StoreStatusMapper.class);
        var probe = mock(StoreProbePort.class);
        var http = mock(HttpPort.class);
        var mail = mock(MailPort.class);
        var service = new StoreStatusServiceImpl();
        PackageBusinessTest.inject(service, "storeStatusMapper", mapper);
        PackageBusinessTest.inject(service, "probe", probe);
        PackageBusinessTest.inject(service, "http", http);
        PackageBusinessTest.inject(service, "mail", mail);
        PackageBusinessTest.inject(service, "settings", new PackageManagementProperties());
        StoreStatus ios = new StoreStatus();
        ios.setStatus(0);
        ios.setPlatform("ios");
        ios.setAppleAppId("123456");
        ios.setStoreRegion("cn");
        ios.setStoreUrl("https://apps.apple.com/cn/app/id123456");
        when(mapper.selectStoreStatusList(any())).thenReturn(List.of(ios));
        when(mapper.updateStoreProbeResult(any(), any())).thenReturn(1);
        when(http.exchange(eq("GET"), eq("https://itunes.apple.com/lookup?id=123456&country=cn"), isNull(), argThat(headers -> headers != null && "Mozilla/5.0".equals(headers.get("User-Agent")))))
                .thenReturn(new HttpPort.Reply(200, "{\"resultCount\":1}"));
        service.getStatus();
        verify(mapper).updateStoreProbeResult(same(ios), argThat(result ->
                result.getStatus() == 1 && "已上架".equals(result.getProductStatus())));
        verify(mail).sendEmail(anyString(), eq("App Store上架"), eq(ios.getStoreUrl()));
        verifyNoInteractions(probe);
    }

    @Test
    void iosNetworkFailureKeepsStatusAndAndroidRowStillProbed() {
        var mapper = mock(StoreStatusMapper.class);
        var probe = mock(StoreProbePort.class);
        var http = mock(HttpPort.class);
        var mail = mock(MailPort.class);
        var service = new StoreStatusServiceImpl();
        PackageBusinessTest.inject(service, "storeStatusMapper", mapper);
        PackageBusinessTest.inject(service, "probe", probe);
        PackageBusinessTest.inject(service, "http", http);
        PackageBusinessTest.inject(service, "mail", mail);
        PackageBusinessTest.inject(service, "settings", new PackageManagementProperties());
        StoreStatus ios = new StoreStatus();
        ios.setStatus(0);
        ios.setPlatform("ios");
        ios.setAppleAppId("123456");
        ios.setStoreRegion("cn");
        ios.setStoreUrl("https://apps.apple.com/cn/app/id123456");
        StoreStatus android = new StoreStatus();
        android.setStatus(0);
        android.setPlatform("android");
        android.setPackageCode("com.follow");
        android.setStoreUrl("https://play.google.com/store/apps/details?id=com.follow");
        when(mapper.selectStoreStatusList(any())).thenReturn(List.of(ios, android));
        when(mapper.updateStoreProbeResult(any(), any())).thenReturn(1);
        when(http.exchange(eq("GET"), eq("https://itunes.apple.com/lookup?id=123456&country=cn"), isNull(), argThat(headers -> headers != null && "Mozilla/5.0".equals(headers.get("User-Agent")))))
                .thenThrow(new RuntimeException("network down"));
        when(probe.getStatus(android.getStoreUrl())).thenReturn(StoreProbePort.Result.listed());
        service.getStatus();
        assertEquals(0, ios.getStatus());
        verify(mapper).updateStoreProbeResult(same(android), argThat(result -> result.getStatus() == 1));
        verify(probe).getStatus(android.getStoreUrl());
        verify(mail).sendEmail(anyString(), eq("GP上架"), eq(android.getStoreUrl()));
        verify(probe, never()).getStatus(ios.getStoreUrl());
    }

    @Test
    void iosDelistingQueuesAppStoreOfflineEmail() {
        var mapper = mock(StoreStatusMapper.class);
        var probe = mock(StoreProbePort.class);
        var http = mock(HttpPort.class);
        var mail = mock(MailPort.class);
        var service = new StoreStatusServiceImpl();
        var queue = PackageBusinessTest.captureDelistMail(service);
        PackageBusinessTest.inject(service, "storeStatusMapper", mapper);
        PackageBusinessTest.inject(service, "probe", probe);
        PackageBusinessTest.inject(service, "http", http);
        PackageBusinessTest.inject(service, "mail", mail);
        PackageBusinessTest.inject(service, "settings", new PackageManagementProperties());
        StoreStatus ios = new StoreStatus();
        ios.setStatus(1);
        ios.setPlatform("ios");
        ios.setAppleAppId("123456");
        ios.setStoreRegion("cn");
        ios.setStoreUrl("https://apps.apple.com/cn/app/id123456");
        when(mapper.selectStoreStatusList(any())).thenReturn(List.of(ios));
        when(mapper.updateStoreProbeResult(any(), any())).thenReturn(1);
        when(http.exchange(eq("GET"), eq("https://itunes.apple.com/lookup?id=123456&country=cn"), isNull(), argThat(headers -> headers != null && "Mozilla/5.0".equals(headers.get("User-Agent")))))
                .thenReturn(new HttpPort.Reply(200, "{\"resultCount\":0}"));
        service.getStatus();
        verify(mapper).updateStoreProbeResult(same(ios), argThat(result -> result.getStatus() == 2
                && "iTunes lookup resultCount=0, country=cn".equals(result.getFailReason())));
        verify(queue).recordTransition(same(ios), eq("App Store下架"), any());
        verifyNoInteractions(mail);
        verifyNoInteractions(probe);
    }

    @Test
    void android503RetryThatStaysUnavailableDoesNotDelist() {
        var mapper = mock(StoreStatusMapper.class);
        var probe = mock(StoreProbePort.class);
        var mail = mock(MailPort.class);
        var service = new StoreStatusServiceImpl();
        PackageBusinessTest.inject(service, "storeStatusMapper", mapper);
        PackageBusinessTest.inject(service, "probe", probe);
        PackageBusinessTest.inject(service, "mail", mail);
        PackageBusinessTest.inject(service, "settings", new PackageManagementProperties());
        StoreStatus android = new StoreStatus();
        android.setStatus(1);
        android.setPlatform("android");
        android.setPackageCode("com.live");
        android.setStoreUrl("https://play.google.com/store/apps/details?id=com.live");
        when(mapper.selectStoreStatusList(any())).thenReturn(List.of(android));
        when(probe.getStatus(android.getStoreUrl())).thenReturn(null);
        service.getStatus();
        assertEquals(1, android.getStatus());
        assertNull(android.getFailDate());
        assertNull(android.getFailReason());
        verify(mapper, never()).updateStoreProbeResult(any(), any());
        verifyNoInteractions(mail);
    }

    @Test
    void blankIosAppleIdSkipsLookupAndKeepsStatus() {
        var mapper = mock(StoreStatusMapper.class);
        var probe = mock(StoreProbePort.class);
        var http = mock(HttpPort.class);
        var mail = mock(MailPort.class);
        var service = new StoreStatusServiceImpl();
        PackageBusinessTest.inject(service, "storeStatusMapper", mapper);
        PackageBusinessTest.inject(service, "probe", probe);
        PackageBusinessTest.inject(service, "http", http);
        PackageBusinessTest.inject(service, "mail", mail);
        PackageBusinessTest.inject(service, "settings", new PackageManagementProperties());
        StoreStatus ios = new StoreStatus();
        ios.setStatus(0);
        ios.setPlatform("ios");
        ios.setPackageCode("com.blank");
        when(mapper.selectStoreStatusList(any())).thenReturn(List.of(ios));
        service.getStatus();
        assertEquals(0, ios.getStatus());
        verifyNoInteractions(http, probe, mail);
    }

    @Test
    void platformJobsFollowTheApplicationPlatform() {
        var mapper = mock(StoreStatusMapper.class);
        var apps = mock(AppManagerMapper.class);
        var probe = mock(StoreProbePort.class);
        var http = mock(HttpPort.class);
        var mail = mock(MailPort.class);
        var service = new StoreStatusServiceImpl();
        PackageBusinessTest.inject(service, "storeStatusMapper", mapper);
        PackageBusinessTest.inject(service, "appManagerMapper", apps);
        PackageBusinessTest.inject(service, "probe", probe);
        PackageBusinessTest.inject(service, "http", http);
        PackageBusinessTest.inject(service, "mail", mail);
        PackageBusinessTest.inject(service, "settings", new PackageManagementProperties());
        StoreStatus ios = new StoreStatus();
        ios.setStatus(0);
        ios.setPackageCode("com.ios");
        ios.setAppleAppId("123456");
        ios.setStoreRegion("us");
        ios.setStoreUrl("https://apps.apple.com/us/app/id123456");
        StoreStatus android = new StoreStatus();
        android.setStatus(0);
        android.setPlatform("android");
        android.setPackageCode("com.android");
        android.setStoreUrl("https://play.google.com/store/apps/details?id=com.android");
        AppManager iosApp = new AppManager();
        iosApp.setPlatform("ios");
        iosApp.setPackageCode("com.ios");
        AppManager androidApp = new AppManager();
        androidApp.setPlatform("android");
        androidApp.setPackageCode("com.android");
        when(mapper.selectStoreStatusList(any())).thenReturn(List.of(ios, android));
        when(mapper.updateStoreProbeResult(any(), any())).thenReturn(1);
        when(apps.selectAppManagerByPlatformAndPackage("android", "com.ios")).thenReturn(null);
        when(apps.selectAppManagerByPlatformAndPackage("ios", "com.ios")).thenReturn(iosApp);
        when(apps.selectAppManagerByPlatformAndPackage("android", "com.android")).thenReturn(androidApp);
        when(http.exchange(eq("GET"), eq("https://itunes.apple.com/lookup?id=123456&country=us"), isNull(), argThat(headers -> headers != null && "Mozilla/5.0".equals(headers.get("User-Agent")))))
                .thenReturn(new HttpPort.Reply(200, "{\"resultCount\":1}"));
        when(probe.getStatus(android.getStoreUrl())).thenReturn(StoreProbePort.Result.listed());
        service.getStatus("ios");
        verify(mapper).updateStoreProbeResult(same(ios), argThat(result -> result.getStatus() == 1));
        verify(mapper, never()).updateStoreProbeResult(same(android), any());
        assertNull(ios.getPlatform());
        verify(probe, never()).getStatus(anyString());
        service.getStatus("android");
        verify(mapper).updateStoreProbeResult(same(android), argThat(result -> result.getStatus() == 1));
        verify(http, times(1)).exchange(anyString(), anyString(), any(), argThat(headers -> headers != null && "Mozilla/5.0".equals(headers.get("User-Agent"))));
    }
}
