package org.jeecg.modules.packagemanagement.application.store;

import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import java.util.function.IntSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jeecg.modules.packagemanagement.application.port.MailPort;
import org.jeecg.modules.packagemanagement.config.PackageManagementProperties;
import org.jeecg.modules.packagemanagement.domain.store.StoreStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class StoreDelistMailService {
    private static final Logger LOG = LoggerFactory.getLogger(StoreDelistMailService.class);
    private static final String READY = """
            sent_at IS NULL AND next_attempt_at <= CURRENT_TIMESTAMP
            AND (claim_until IS NULL OR claim_until <= CURRENT_TIMESTAMP)
            """;

    private record Notification(long id, String packageCode, String subject, String url, String failEmail, int attempts) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final MailPort mail;
    private final PackageManagementProperties settings;

    public StoreDelistMailService(JdbcTemplate jdbc, TransactionTemplate transactions, MailPort mail,
                                  PackageManagementProperties settings) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.mail = mail;
        this.settings = settings;
    }

    public int recordTransition(StoreStatus listing, String subject, IntSupplier updateListing) {
        return Objects.requireNonNull(transactions.execute(transaction -> {
            int changed = updateListing.getAsInt();
            if (changed > 0) {
                jdbc.update("""
                        INSERT INTO pkg_store_delist_mail (store_status_id, package_code, subject, store_url, fail_email)
                        VALUES (?, ?, ?, ?, ?)
                        """, listing.getId(), listing.getPackageCode(), subject, listing.getStoreUrl(),
                        listing.getFailEmail());
            }
            return changed;
        }));
    }

    public void sendDue() {
        var notifications = jdbc.query("""
                SELECT n.id, n.package_code, n.subject, n.store_url, n.attempts,
                       CASE WHEN s.id IS NULL THEN n.fail_email ELSE s.fail_email END AS fail_email
                FROM (SELECT * FROM pkg_store_delist_mail WHERE
                """ + READY + """
                ORDER BY next_attempt_at, id LIMIT 20) n
                LEFT JOIN pkg_store_status s ON s.id = n.store_status_id
                """, (row, index) -> new Notification(row.getLong("id"), row.getString("package_code"),
                row.getString("subject"), row.getString("store_url"), row.getString("fail_email"),
                row.getInt("attempts")));
        for (Notification notification : notifications) {
            send(notification);
        }
    }

    private void send(Notification notification) {
        String token = UUID.randomUUID().toString();
        int claimed = jdbc.update("""
                UPDATE pkg_store_delist_mail
                SET claim_token = ?, claim_until = TIMESTAMPADD(MINUTE, 15, CURRENT_TIMESTAMP)
                WHERE id = ? AND attempts = ? AND
                """ + READY, token, notification.id(), notification.attempts());
        if (claimed == 0) {
            return;
        }
        try {
            String recipients = Stream.of(settings.getStoreRecipients(), notification.failEmail())
                    .filter(Objects::nonNull)
                    .flatMap(value -> Arrays.stream(value.split(",")))
                    .map(String::trim)
                    .filter(value -> !value.isEmpty())
                    .distinct()
                    .collect(Collectors.joining(","));
            if (recipients.isEmpty()) {
                throw new IllegalStateException("No recipients configured for store delisting");
            }
            mail.sendEmail(recipients, notification.subject(), notification.url());
        } catch (RuntimeException failure) {
            int delayMinutes = 1 << Math.min(notification.attempts(), 6);
            jdbc.update("""
                    UPDATE pkg_store_delist_mail
                    SET attempts = attempts + 1, next_attempt_at = TIMESTAMPADD(MINUTE, ?, CURRENT_TIMESTAMP),
                        claim_token = NULL, claim_until = NULL
                    WHERE id = ? AND claim_token = ?
                    """, delayMinutes, notification.id(), token);
            LOG.warn("Store delisting mail failed id={} package={}, retry scheduled",
                    notification.id(), notification.packageCode(), failure);
            return;
        }
        jdbc.update("""
                UPDATE pkg_store_delist_mail
                SET sent_at = CURRENT_TIMESTAMP, claim_token = NULL, claim_until = NULL
                WHERE id = ? AND claim_token = ?
                """, notification.id(), token);
    }
}
