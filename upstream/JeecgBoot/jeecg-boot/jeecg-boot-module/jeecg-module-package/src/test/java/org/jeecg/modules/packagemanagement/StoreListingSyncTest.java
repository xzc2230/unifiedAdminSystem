package org.jeecg.modules.packagemanagement;

import org.jeecg.modules.packagemanagement.application.apps.impl.AppManagerServiceImpl;
import org.jeecg.modules.packagemanagement.domain.app.AppManager;
import org.jeecg.modules.packagemanagement.domain.store.StoreStatus;
import org.jeecg.modules.packagemanagement.infrastructure.persistence.mapper.AppManagerMapper;
import org.jeecg.modules.packagemanagement.infrastructure.persistence.mapper.StoreStatusMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import org.jeecg.modules.packagemanagement.exception.PackageFailure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

class StoreListingSyncTest {

    @Test
    void createsIosListingWithoutAppleIdAndUpdatesTheSameRecordWhenIdIsAdded() {
        var mapper = mock(AppManagerMapper.class);
        var stores = mock(StoreStatusMapper.class);
        var service = new AppManagerServiceImpl();
        PackageBusinessTest.inject(service, "appManagerMapper", mapper);
        PackageBusinessTest.inject(service, "storeStatusMapper", stores);

        var app = new AppManager();
        app.setId(1L);
        app.setPlatform("ios");
        app.setPackageCode("com.test");
        when(mapper.insertAppManager(app)).thenReturn(1);
        assertEquals(1, service.insertAppManager(app));

        var inserted = ArgumentCaptor.forClass(StoreStatus.class);
        verify(stores).insertStoreStatus(inserted.capture());
        var listing = inserted.getValue();
        assertEquals("ios", listing.getPlatform());
        assertEquals(0, listing.getStatus());
        assertNull(listing.getAppleAppId());
        assertNull(listing.getStoreUrl());
        listing.setId(9L);

        var edited = new AppManager();
        edited.setId(app.getId());
        edited.setPlatform(app.getPlatform());
        edited.setPackageCode(app.getPackageCode());
        edited.setAppleAppId("123456");
        edited.setStoreRegion("cn");
        when(mapper.selectAppManagerById(app.getId())).thenReturn(app);
        when(stores.selectStoreStatusByPlatformAndPackage("ios", "com.test")).thenReturn(listing);
        when(mapper.updateAppManager(edited)).thenReturn(1);

        assertEquals(1, service.updateAppManager(edited));
        verify(stores).resetStoreListing(argThat(row -> Long.valueOf(9L).equals(row.getId())
                && row.getStatus() == 0 && "123456".equals(row.getAppleAppId())
                && "cn".equals(row.getStoreRegion())
                && "https://apps.apple.com/cn/app/id123456".equals(row.getStoreUrl())));
        verify(stores, times(1)).insertStoreStatus(any());
        verify(stores, never()).updateStoreStatus(any());
    }

    @ParameterizedTest
    @CsvSource({"true,", "false,' '", "true,123456"})
    void savingSameAppleIdRepairsMissingStoreFieldsOnceWithoutResettingStatus(boolean includesAppleId, String storedAppleId) {
        var mapper = mock(AppManagerMapper.class);
        var stores = mock(StoreStatusMapper.class);
        var service = new AppManagerServiceImpl();
        PackageBusinessTest.inject(service, "appManagerMapper", mapper);
        PackageBusinessTest.inject(service, "storeStatusMapper", stores);

        var previous = new AppManager();
        previous.setId(1L);
        previous.setPlatform("ios");
        previous.setPackageCode("com.test");
        previous.setAppleAppId("123456");
        previous.setStoreRegion("cn");
        var app = new AppManager();
        app.setId(previous.getId());
        app.setPlatform(previous.getPlatform());
        app.setPackageCode(previous.getPackageCode());
        if (includesAppleId) app.setAppleAppId(previous.getAppleAppId());
        app.setStoreRegion("cn");
        var listing = new StoreStatus();
        listing.setId(9L);
        listing.setPlatform("ios");
        listing.setPackageCode("com.test");
        listing.setAppleAppId(storedAppleId);
        listing.setStatus(1);
        listing.setProductStatus("APPROVED");
        var successDate = new java.util.Date(1000);
        listing.setSuccessDate(successDate);
        listing.setSuccessEmail("store@example.test");
        when(mapper.selectAppManagerById(app.getId())).thenReturn(previous);
        when(stores.selectStoreStatusByPlatformAndPackage("ios", "com.test")).thenReturn(listing);
        when(mapper.updateAppManager(app)).thenReturn(1);
        when(stores.updateStoreStatus(any())).thenAnswer(invocation -> {
            StoreStatus patch = invocation.getArgument(0);
            listing.setAppleAppId(patch.getAppleAppId());
            listing.setStoreRegion(patch.getStoreRegion());
            listing.setStoreUrl(patch.getStoreUrl());
            return 1;
        });

        assertEquals(1, service.updateAppManager(app));
        assertEquals("123456", listing.getAppleAppId());
        assertEquals("cn", listing.getStoreRegion());
        assertEquals("https://apps.apple.com/cn/app/id123456", listing.getStoreUrl());
        assertEquals(1, service.updateAppManager(app));

        var patch = ArgumentCaptor.forClass(StoreStatus.class);
        verify(stores, times(1)).updateStoreStatus(patch.capture());
        assertEquals(listing.getId(), patch.getValue().getId());
        assertNull(patch.getValue().getStatus());
        assertNull(patch.getValue().getProductStatus());
        assertNull(patch.getValue().getSuccessDate());
        assertNull(patch.getValue().getSuccessEmail());
        assertEquals(1, listing.getStatus());
        assertEquals("APPROVED", listing.getProductStatus());
        assertEquals(successDate, listing.getSuccessDate());
        assertEquals("store@example.test", listing.getSuccessEmail());
        verify(stores, never()).resetStoreListing(any());
        verify(stores, never()).insertStoreStatus(any());
    }

    @Test
    void iosInsertWritesAppStoreUrlAndAndroidDuplicateStaysIndependent() {
        var mapper = mock(AppManagerMapper.class);
        var stores = mock(StoreStatusMapper.class);
        var service = new AppManagerServiceImpl();
        PackageBusinessTest.inject(service, "appManagerMapper", mapper);
        PackageBusinessTest.inject(service, "storeStatusMapper", stores);
        AppManager ios = new AppManager();
        ios.setPlatform("ios");
        ios.setPackageCode("com.test");
        ios.setAppleAppId("123456");
        when(mapper.selectAppManagerByPlatformAndPackage("ios", "com.test")).thenReturn(null);
        when(stores.selectStoreStatusByPlatformAndPackage("ios", "com.test")).thenReturn(null);
        when(mapper.insertAppManager(ios)).thenReturn(1);
        assertEquals(1, service.insertAppManager(ios));
        verify(stores).insertStoreStatus(argThat(row ->
                "ios".equals(row.getPlatform())
                        && row.getStatus() == 0
                        && "https://apps.apple.com/us/app/id123456".equals(row.getStoreUrl())));
    }

    @Test
    void updateAppleIdChangeResetsStoreListingAndUrl() {
        var mapper = mock(AppManagerMapper.class);
        var stores = mock(StoreStatusMapper.class);
        var service = new AppManagerServiceImpl();
        PackageBusinessTest.inject(service, "appManagerMapper", mapper);
        PackageBusinessTest.inject(service, "storeStatusMapper", stores);

        AppManager previous = new AppManager();
        previous.setId(1L);
        previous.setPlatform("ios");
        previous.setPackageCode("com.test");
        previous.setAppleAppId("111111");
        previous.setStoreRegion("cn");

        AppManager updated = new AppManager();
        updated.setId(1L);
        updated.setPlatform("ios");
        updated.setPackageCode("com.test");
        updated.setAppleAppId("222222");
        updated.setStoreRegion("cn");

        StoreStatus existing = new StoreStatus();
        existing.setId(9L);
        existing.setPlatform("ios");
        existing.setPackageCode("com.test");
        existing.setStatus(1);
        existing.setStoreUrl("https://apps.apple.com/cn/app/id111111");

        when(mapper.selectAppManagerById(1L)).thenReturn(previous);
        when(stores.selectStoreStatusByPlatformAndPackage("ios", "com.test")).thenReturn(existing);
        when(mapper.updateAppManager(updated)).thenReturn(1);

        assertEquals(1, service.updateAppManager(updated));

        verify(stores).resetStoreListing(argThat(row ->
                row.getStatus() == 0
                        && "https://apps.apple.com/cn/app/id222222".equals(row.getStoreUrl())
                        && "222222".equals(row.getAppleAppId())));
        verify(stores, never()).insertStoreStatus(any());
    }

    @Test
    void updateNameOnlySkipsStoreResetAndInsert() {
        var mapper = mock(AppManagerMapper.class);
        var stores = mock(StoreStatusMapper.class);
        var service = new AppManagerServiceImpl();
        PackageBusinessTest.inject(service, "appManagerMapper", mapper);
        PackageBusinessTest.inject(service, "storeStatusMapper", stores);

        AppManager previous = new AppManager();
        previous.setId(1L);
        previous.setPlatform("android");
        previous.setPackageCode("com.test");
        previous.setAppName("Old Name");

        AppManager updated = new AppManager();
        updated.setId(1L);
        updated.setPlatform("android");
        updated.setPackageCode("com.test");
        updated.setAppName("New Name");

        StoreStatus existing = new StoreStatus();
        existing.setPlatform("android");
        existing.setPackageCode("com.test");
        existing.setStatus(1);

        when(mapper.selectAppManagerById(1L)).thenReturn(previous);
        when(stores.selectStoreStatusByPlatformAndPackage("android", "com.test")).thenReturn(existing);
        when(mapper.updateAppManager(updated)).thenReturn(1);

        assertEquals(1, service.updateAppManager(updated));

        verify(stores, never()).resetStoreListing(any());
        verify(stores, never()).insertStoreStatus(any());
    }

    @Test
    void updateIosToAndroidClearsAppRowAppleFields() {
        var mapper = mock(AppManagerMapper.class);
        var stores = mock(StoreStatusMapper.class);
        var service = new AppManagerServiceImpl();
        PackageBusinessTest.inject(service, "appManagerMapper", mapper);
        PackageBusinessTest.inject(service, "storeStatusMapper", stores);

        AppManager previous = new AppManager();
        previous.setId(1L);
        previous.setPlatform("ios");
        previous.setPackageCode("com.test");
        previous.setAppleAppId("123456");
        previous.setStoreRegion("cn");

        AppManager updated = new AppManager();
        updated.setId(1L);
        updated.setPlatform("android");
        updated.setPackageCode("com.test");

        StoreStatus androidStore = new StoreStatus();
        androidStore.setId(9L);
        androidStore.setPlatform("android");
        androidStore.setPackageCode("com.test");
        androidStore.setStatus(1);

        when(mapper.selectAppManagerById(1L)).thenReturn(previous);
        when(stores.selectStoreStatusByPlatformAndPackage("android", "com.test")).thenReturn(androidStore);
        when(mapper.updateAppManager(updated)).thenReturn(1);

        assertEquals(1, service.updateAppManager(updated));

        verify(mapper).clearAppManagerAppleStoreIdentity(1L);
        verify(stores).resetStoreListing(any());
    }

    @Test
    void updatePackageCodeMovesTheExistingStoreRow() {
        var mapper = mock(AppManagerMapper.class);
        var stores = mock(StoreStatusMapper.class);
        var service = new AppManagerServiceImpl();
        PackageBusinessTest.inject(service, "appManagerMapper", mapper);
        PackageBusinessTest.inject(service, "storeStatusMapper", stores);

        AppManager previous = new AppManager();
        previous.setId(1L);
        previous.setPlatform("ios");
        previous.setPackageCode("com.old");
        previous.setAppleAppId("123456");
        previous.setStoreRegion("us");

        AppManager updated = new AppManager();
        updated.setId(1L);
        updated.setPlatform("ios");
        updated.setPackageCode("com.new");
        updated.setAppleAppId("123456");
        updated.setStoreRegion("us");

        StoreStatus existing = new StoreStatus();
        existing.setId(9L);
        existing.setPlatform("ios");
        existing.setPackageCode("com.old");
        existing.setStatus(1);

        when(mapper.selectAppManagerById(1L)).thenReturn(previous);
        when(mapper.selectAppManagerByPlatformAndPackage("ios", "com.new")).thenReturn(null);
        when(stores.selectStoreStatusByPlatformAndPackage("ios", "com.new")).thenReturn(null);
        when(stores.selectStoreStatusByPlatformAndPackage("ios", "com.old")).thenReturn(existing);
        when(mapper.updateAppManager(updated)).thenReturn(1);

        assertEquals(1, service.updateAppManager(updated));

        verify(stores).resetStoreListing(argThat(row ->
                row.getId() == 9L && "com.new".equals(row.getPackageCode()) && "ios".equals(row.getPlatform())));
        verify(stores, never()).insertStoreStatus(any());
    }

    @Test
    void updateRejectsPackageCodeAlreadyUsedOnTheSamePlatform() {
        var mapper = mock(AppManagerMapper.class);
        var stores = mock(StoreStatusMapper.class);
        var service = new AppManagerServiceImpl();
        PackageBusinessTest.inject(service, "appManagerMapper", mapper);
        PackageBusinessTest.inject(service, "storeStatusMapper", stores);

        AppManager previous = new AppManager();
        previous.setId(1L);
        previous.setPlatform("android");
        previous.setPackageCode("com.old");
        AppManager updated = new AppManager();
        updated.setId(1L);
        updated.setPlatform("android");
        updated.setPackageCode("com.new");
        AppManager other = new AppManager();
        other.setId(2L);
        when(mapper.selectAppManagerById(1L)).thenReturn(previous);
        when(mapper.selectAppManagerByPlatformAndPackage("android", "com.new")).thenReturn(other);

        assertThrows(PackageFailure.class, () -> service.updateAppManager(updated));
        verify(mapper, never()).updateAppManager(any());
    }
}
