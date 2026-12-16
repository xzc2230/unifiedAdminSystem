package org.jeecg.modules.packagemanagement;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.jeecg.modules.packagemanagement.application.apps.impl.AppManagerServiceImpl;
import org.jeecg.modules.packagemanagement.application.port.HttpPort;
import org.jeecg.modules.packagemanagement.application.port.MailPort;
import org.jeecg.modules.packagemanagement.application.store.impl.StoreStatusServiceImpl;
import org.jeecg.modules.packagemanagement.config.PackageManagementProperties;
import org.jeecg.modules.packagemanagement.domain.app.AppManager;
import org.jeecg.modules.packagemanagement.domain.store.StoreStatus;
import org.jeecg.modules.packagemanagement.infrastructure.persistence.mapper.AppManagerMapper;
import org.jeecg.modules.packagemanagement.infrastructure.persistence.mapper.StoreStatusMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.InputStream;
import java.net.URI;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PackagePersistenceMySqlIntegrationTest {
    private static final String XML_ROOT =
            "org/jeecg/modules/packagemanagement/infrastructure/persistence/mapper/xml/";

    @Test
    void actualApplicationUpdateSqlPassesTheHostSafetyInterceptor() throws Exception {
        Configuration configuration = new Configuration();
        loadMapper(configuration, "AppManagerMapper.xml");
        AppManager app = new AppManager();
        app.setId(123L);app.setAppName("shared edit");app.setUrl("https://example.com");
        app.setGaidAidThreshold(1);app.setWhetherTimezoneRestrict(0);
        String statement = AppManagerMapper.class.getName()+".updateAppManager";
        String sql = configuration.getMappedStatement(statement).getBoundSql(app).getSql();
        var safety = new com.baomidou.mybatisplus.extension.plugins.inner.BlockAttackInnerInterceptor();
        assertDoesNotThrow(()->safety.parserMulti(sql,null),"real host interceptor must accept generated edit SQL");
    }

    @Test
    void guardedProbeUpdateSqlPassesTheHostSafetyInterceptor() throws Exception {
        var configuration = new Configuration();
        loadMapper(configuration, "StoreStatusMapper.xml");
        var listing = new StoreStatus();
        listing.setId(123L);
        listing.setStatus(0);
        var result = new StoreStatus();
        result.setStatus(1);
        var statement = configuration.getMappedStatement(StoreStatusMapper.class.getName() + ".updateStoreProbeResult");
        var sql = statement.getBoundSql(java.util.Map.of("listing", listing, "result", result)).getSql();
        var safety = new com.baomidou.mybatisplus.extension.plugins.inner.BlockAttackInnerInterceptor();
        assertDoesNotThrow(() -> safety.parserMulti(sql, null));
    }

    @Test
    void explicitHistoricalIdsAreInsertedAndReadBackThroughMyBatis() throws Exception {
        SqlSessionFactory factory = localMySqlFactory();

        long managerId = ThreadLocalRandom.current().nextLong(6_000_000_000_000L, 7_000_000_000_000L);
        long storeId = ThreadLocalRandom.current().nextLong(7_000_000_000_000L, 8_000_000_000_000L);
        String code = "migration-test-" + managerId;
        try (SqlSession session = factory.openSession(false)) {
            try {
                AppManager manager = new AppManager();
                manager.setId(managerId);
                manager.setPackageCode(code);
                AppManagerMapper managers = session.getMapper(AppManagerMapper.class);
                assertEquals(1, managers.insertAppManager(manager));
                AppManager storedManager = managers.selectAppManagerById(managerId);
                assertNotNull(storedManager);
                assertEquals(managerId, storedManager.getId());
                assertEquals(code, storedManager.getPackageCode());

                StoreStatus status = new StoreStatus();
                status.setId(storeId);
                status.setPackageCode(code);
                StoreStatusMapper stores = session.getMapper(StoreStatusMapper.class);
                assertEquals(1, stores.insertStoreStatus(status));
                StoreStatus storedStatus = stores.selectStoreStatusById(storeId);
                assertNotNull(storedStatus);
                assertEquals(storeId, storedStatus.getId());
                assertEquals(code, storedStatus.getPackageCode());
            } finally {
                session.rollback(true);
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"1, '', 0", "0, 654321, 1"})
    void delayedIosProbeCannotOverwriteAnAppleIdEditedDuringLookup(int oldStatus, String newAppleId, int resultCount)
            throws Exception {
        SqlSessionFactory factory = localMySqlFactory();
        String code = "probe-race-" + java.util.UUID.randomUUID();
        long oldAppleId = ThreadLocalRandom.current().nextLong(10_000_000L, 99_999_999L);
        var lookupStarted = new CountDownLatch(1);
        var returnLookup = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        var http = mock(HttpPort.class);
        var mail = mock(MailPort.class);
        try (SqlSession editor = factory.openSession(false)) {
            var apps = editor.getMapper(AppManagerMapper.class);
            var stores = editor.getMapper(StoreStatusMapper.class);
            var appService = new AppManagerServiceImpl();
            PackageBusinessTest.inject(appService, "appManagerMapper", apps);
            PackageBusinessTest.inject(appService, "storeStatusMapper", stores);

            var app = new AppManager();
            app.setPackageCode(code);
            app.setPlatform("ios");
            app.setStoreRegion("cn");
            app.setAppleAppId(Long.toString(oldAppleId));
            assertEquals(1, appService.insertAppManager(app));
            var listing = stores.selectStoreStatusByPlatformAndPackage("ios", code);
            var initialStatus = new StoreStatus();
            initialStatus.setId(listing.getId());
            initialStatus.setStatus(oldStatus);
            initialStatus.setSuccessEmail("store@example.test");
            initialStatus.setFailEmail("store@example.test");
            stores.updateStoreStatus(initialStatus);
            editor.commit();

            when(http.exchange(eq("GET"), eq("https://itunes.apple.com/lookup?id=" + oldAppleId + "&country=cn"),
                    isNull(), anyMap())).thenAnswer(invocation -> {
                        lookupStarted.countDown();
                        assertTrue(returnLookup.await(15, TimeUnit.SECONDS), "wait for the application edit");
                        return new HttpPort.Reply(200, "{\"resultCount\":" + resultCount + "}");
                    });
            var probe = executor.submit(() -> {
                try (SqlSession job = factory.openSession(true)) {
                    var service = new StoreStatusServiceImpl();
                    PackageBusinessTest.captureDelistMail(service);
                    PackageBusinessTest.inject(service, "storeStatusMapper", job.getMapper(StoreStatusMapper.class));
                    PackageBusinessTest.inject(service, "http", http);
                    PackageBusinessTest.inject(service, "mail", mail);
                    PackageBusinessTest.inject(service, "settings", new PackageManagementProperties());
                    service.getStatus("ios");
                }
            });
            try {
                assertTrue(lookupStarted.await(15, TimeUnit.SECONDS), "probe must read the old listing first");
                app.setAppleAppId(newAppleId);
                assertEquals(1, appService.updateAppManager(app));
                editor.commit();
                returnLookup.countDown();
                probe.get(15, TimeUnit.SECONDS);

                var current = stores.selectStoreStatusById(listing.getId());
                String expectedAppleId = newAppleId.isEmpty() ? null : newAppleId;
                assertEquals(expectedAppleId, apps.selectAppManagerById(app.getId()).getAppleAppId());
                assertEquals(expectedAppleId, current.getAppleAppId());
                assertEquals(expectedAppleId == null ? null : "https://apps.apple.com/cn/app/id" + expectedAppleId,
                        current.getStoreUrl());
                assertEquals(0, current.getStatus());
                assertNull(current.getProductStatus());
                assertNull(current.getSuccessDate());
                assertNull(current.getFailDate());
                assertNull(current.getFailReason());
                verifyNoInteractions(mail);
            } finally {
                returnLookup.countDown();
                try {
                    probe.get(15, TimeUnit.SECONDS);
                } finally {
                    stores.deleteStoreStatusById(listing.getId());
                    apps.deleteAppManagerById(app.getId());
                    editor.commit();
                }
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void matchingProbeUpdatesDetectionFieldsOnceAndPreservesStoreSettings() throws Exception {
        var factory = localMySqlFactory();
        try (SqlSession session = factory.openSession(false)) {
            try {
                var stores = session.getMapper(StoreStatusMapper.class);
                var listing = new StoreStatus();
                listing.setPackageCode("probe-match-" + java.util.UUID.randomUUID());
                listing.setPlatform("ios");
                listing.setAppleAppId("123456");
                listing.setStoreRegion("cn");
                listing.setStoreUrl("https://apps.apple.com/cn/app/id123456");
                listing.setStatus(0);
                assertEquals(1, stores.insertStoreStatus(listing));
                var snapshot = stores.selectStoreStatusById(listing.getId());

                var mailChange = new StoreStatus();
                mailChange.setId(listing.getId());
                mailChange.setSuccessEmail("current@example.test");
                stores.updateStoreStatus(mailChange);
                var result = new StoreStatus();
                result.setStatus(1);
                result.setProductStatus("已上架");
                result.setSuccessDate(new java.util.Date());
                assertEquals(1, stores.updateStoreProbeResult(snapshot, result));
                assertEquals(0, stores.updateStoreProbeResult(snapshot, result));

                var saved = stores.selectStoreStatusById(listing.getId());
                assertEquals(1, saved.getStatus());
                assertEquals("已上架", saved.getProductStatus());
                assertNotNull(saved.getSuccessDate());
                assertEquals(listing.getAppleAppId(), saved.getAppleAppId());
                assertEquals(listing.getStoreRegion(), saved.getStoreRegion());
                assertEquals(listing.getStoreUrl(), saved.getStoreUrl());
                assertEquals("current@example.test", saved.getSuccessEmail());
            } finally {
                session.rollback(true);
            }
        }
    }

    private SqlSessionFactory localMySqlFactory() throws Exception {
        String url = System.getenv("PACKAGE_TEST_MYSQL_URL");
        String user = System.getenv("PACKAGE_TEST_MYSQL_USER");
        String password = System.getenv("PACKAGE_TEST_MYSQL_PASSWORD");
        assumeTrue(url != null && !url.isBlank() && user != null && !user.isBlank()
                && password != null && !password.isBlank(), "local package test database is not configured");

        assertTrue(url.startsWith("jdbc:mysql://"), "test URL must use MySQL JDBC");
        URI target = URI.create(url.substring("jdbc:".length()));
        assertEquals("127.0.0.1", target.getHost());
        assertEquals(13317, target.getPort());
        assertEquals("/package_migration_test", target.getPath());
        assertEquals("package_test", user);

        var configuration = new Configuration(new Environment("package-migration-test",
                new JdbcTransactionFactory(), new UnpooledDataSource("com.mysql.cj.jdbc.Driver", url, user, password)));
        loadMapper(configuration, "AppManagerMapper.xml");
        loadMapper(configuration, "StoreStatusMapper.xml");
        return new SqlSessionFactoryBuilder().build(configuration);
    }

    private void loadMapper(Configuration configuration, String filename) throws Exception {
        String resource = XML_ROOT + filename;
        try (InputStream input = getClass().getClassLoader().getResourceAsStream(resource)) {
            assertNotNull(input, resource);
            new XMLMapperBuilder(input, configuration, resource, configuration.getSqlFragments()).parse();
        }
    }
}
