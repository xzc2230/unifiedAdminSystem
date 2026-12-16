package org.jeecg.modules.packagemanagement;

import java.net.URI;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.jeecg.modules.packagemanagement.application.port.MailPort;
import org.jeecg.modules.packagemanagement.application.store.StoreDelistMailService;
import org.jeecg.modules.packagemanagement.config.PackageManagementProperties;
import org.jeecg.modules.packagemanagement.domain.store.StoreStatus;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.*;

class StoreDelistMailMySqlTest {
    @Test
    void failedMailRetriesAndAConfirmedSendIsNotRepeatedByAnotherWorker() throws Exception {
        String url = System.getenv("PACKAGE_TEST_MYSQL_URL");
        String user = System.getenv("PACKAGE_TEST_MYSQL_USER");
        String password = System.getenv("PACKAGE_TEST_MYSQL_PASSWORD");
        assumeTrue(url != null && user != null && password != null, "disposable MySQL is not configured");
        assertTrue(url.startsWith("jdbc:mysql://"));
        URI target = URI.create(url.substring("jdbc:".length()));
        assertEquals("127.0.0.1", target.getHost());
        assertEquals(13317, target.getPort());
        assertEquals("/package_migration_test", target.getPath());
        assertEquals("package_test", user);

        var dataSource = new DriverManagerDataSource(url, user, password);
        var jdbc = new JdbcTemplate(dataSource);
        var transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        var mail = mock(MailPort.class);
        var settings = new PackageManagementProperties();
        settings.setStoreRecipients("");
        var notifications = new StoreDelistMailService(jdbc, transactions, mail, settings);
        long storeId = ThreadLocalRandom.current().nextLong(6_000_000_000_000L, 7_000_000_000_000L);
        String packageCode = "mail-retry-" + storeId;
        String storeUrl = "https://play.google.com/store/apps/details?id=" + packageCode;
        String recipient = "store@example.test";
        String subject = "GP下架";
        var listing = new StoreStatus();
        listing.setId(storeId);
        listing.setPackageCode(packageCode);
        listing.setStoreUrl(storeUrl);
        listing.setFailEmail(recipient);

        jdbc.update("INSERT INTO pkg_store_status(id, package_code, platform, status, fail_email) VALUES (?, ?, 'android', 1, ?)",
                storeId, packageCode, recipient);
        try {
            var invalidListing = new StoreStatus();
            assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                    () -> notifications.recordTransition(invalidListing, subject, () ->
                            jdbc.update("UPDATE pkg_store_status SET status=2 WHERE id=? AND status=1", storeId)));
            assertEquals(1, jdbc.queryForObject("SELECT status FROM pkg_store_status WHERE id=?", Integer.class, storeId));
            assertEquals(1, notifications.recordTransition(listing, subject, () ->
                    jdbc.update("UPDATE pkg_store_status SET status=2 WHERE id=? AND status=1", storeId)));
            assertEquals(0, notifications.recordTransition(listing, subject, () ->
                    jdbc.update("UPDATE pkg_store_status SET status=2 WHERE id=? AND status=1", storeId)));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM pkg_store_delist_mail WHERE store_status_id=?",
                    Integer.class, storeId));

            var sendStarted = new CountDownLatch(1);
            var allowSend = new CountDownLatch(1);
            doThrow(new IllegalStateException("simulated SMTP failure")).doAnswer(invocation -> {
                sendStarted.countDown();
                assertTrue(allowSend.await(15, TimeUnit.SECONDS));
                return null;
            }).when(mail).sendEmail(recipient, subject, storeUrl);
            notifications.sendDue();
            notifications.sendDue();
            verify(mail, times(1)).sendEmail(recipient, subject, storeUrl);
            assertEquals(1, jdbc.queryForObject("SELECT attempts FROM pkg_store_delist_mail WHERE store_status_id=?",
                    Integer.class, storeId));
            jdbc.update("UPDATE pkg_store_delist_mail SET next_attempt_at=CURRENT_TIMESTAMP WHERE store_status_id=?", storeId);

            var executor = Executors.newSingleThreadExecutor();
            var sending = executor.submit(notifications::sendDue);
            try {
                assertTrue(sendStarted.await(15, TimeUnit.SECONDS));
                new StoreDelistMailService(jdbc, transactions, mail, settings).sendDue();
            } finally {
                allowSend.countDown();
                try {
                    sending.get(15, TimeUnit.SECONDS);
                } finally {
                    executor.shutdownNow();
                }
            }
            notifications.sendDue();
            verify(mail, times(2)).sendEmail(recipient, subject, storeUrl);
            assertEquals(1, jdbc.queryForObject(
                    "SELECT COUNT(*) FROM pkg_store_delist_mail WHERE store_status_id=? AND sent_at IS NOT NULL",
                    Integer.class, storeId));
        } finally {
            jdbc.update("DELETE FROM pkg_store_delist_mail WHERE store_status_id=?", storeId);
            jdbc.update("DELETE FROM pkg_store_status WHERE id=?", storeId);
        }
    }
}
