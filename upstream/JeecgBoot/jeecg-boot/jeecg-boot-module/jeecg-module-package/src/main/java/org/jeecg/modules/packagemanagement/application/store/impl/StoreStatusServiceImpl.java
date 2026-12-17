package org.jeecg.modules.packagemanagement.application.store.impl;

import org.jeecg.modules.packagemanagement.application.legacy.DateUtils;
import org.jeecg.modules.packagemanagement.domain.app.AppManager;
import org.jeecg.modules.packagemanagement.domain.store.StoreStatus;
import org.jeecg.modules.packagemanagement.infrastructure.persistence.mapper.AppManagerMapper;
import org.jeecg.modules.packagemanagement.infrastructure.persistence.mapper.StoreStatusMapper;
import org.jeecg.modules.packagemanagement.application.port.StoreProbePort;
import org.jeecg.modules.packagemanagement.application.store.IStoreStatusService;
import org.jeecg.modules.packagemanagement.application.store.StoreDelistReason;
import org.jeecg.modules.packagemanagement.application.store.StoreDelistMailService;
import org.jeecg.modules.packagemanagement.application.store.StoreListing;
import org.jeecg.modules.packagemanagement.application.store.StoreStatusQuery;


import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


/**
 * 包统计Service业务层处理
 *
 * @author ruoyi
 * @date 2023-11-04
 */
@Service
public class StoreStatusServiceImpl implements IStoreStatusService {
    private record ProbeObservation(Boolean online, String reason, String productStatus) {
        private ProbeObservation(Boolean online, String reason) {
            this(online, reason, null);
        }
    }
    private static final Pattern ITUNES_RESULT_COUNT = Pattern.compile("\"resultCount\"\\s*:\\s*(\\d+)");
    /** Apple lookup returns resultCount 0 for the Java client identity. A browser identity returns the listing. */
    private static final Map<String, String> ITUNES_HEADERS = Map.of("User-Agent", "Mozilla/5.0");
    @Autowired
    private org.jeecg.modules.packagemanagement.application.port.HttpPort http;
    @Autowired
    private org.jeecg.modules.packagemanagement.application.port.StoreProbePort probe;
    @Autowired
    private org.jeecg.modules.packagemanagement.application.port.MailPort mail;
    @Autowired
    private org.jeecg.modules.packagemanagement.config.PackageManagementProperties settings;
    @Autowired
    private StoreStatusMapper storeStatusMapper;
    @Autowired
    private AppManagerMapper appManagerMapper;
    @Autowired
    private StoreDelistMailService delistMail;

    /**
     * 查询包状态
     *
     * @param id 包状态主键
     * @return 包状态
     */
    @Override
    public StoreStatus selectStoreStatusById(Long id) {
        return storeStatusMapper.selectStoreStatusById(id);
    }


    /**
     * 查询包状态列表
     *
     * @param storeStatus 包状态
     * @return 包状态
     */
    @Override
    public List<StoreStatus> selectStoreStatusList(StoreStatus storeStatus) {
        StoreStatusQuery.apply(storeStatus);
        return storeStatusMapper.selectStoreStatusList(storeStatus);
    }


    /**
     * 新增包状态
     *
     * @param storeStatus 包状态
     * @return 结果
     */
    @Override
    public int insertStoreStatus(StoreStatus storeStatus) {
        StoreListing.normalizeNewListing(storeStatus);
        if (storeStatusMapper.selectStoreStatusByPlatformAndPackage(storeStatus.getPlatform(), storeStatus.getPackageCode()) != null) {
            return -1;
        }
        storeStatus.setCreateDate(DateUtils.getNowDate());
        return storeStatusMapper.insertStoreStatus(storeStatus);
    }

    /**
     * 修改包状态
     *
     * @param storeStatus 包状态
     * @return 结果
     */

    /**
     * 批量删除包状态
     *
     * @param ids 需要删除的包状态主键
     * @return 结果
     */
    @Override
    public int deleteStoreStatusByIds(Long[] ids) {
        return storeStatusMapper.deleteStoreStatusByIds(ids);
    }

    /**
     * 删除包状态信息
     *
     * @param id 包状态主键
     * @return 结果
     */
    @Override
    public int deleteStoreStatusById(Long id) {
        return storeStatusMapper.deleteStoreStatusById(id);
    }

    @Override
    public int updateStoreStatus(StoreStatus storeStatus) {
        return storeStatusMapper.updateStoreStatus(storeStatus);
    }

    @Override
    public void getStatus() {
        getStatus(null);
    }

    @Override
    public void getStatus(String platform) {
        String only = platform == null || platform.isBlank() ? null : platform.trim().toLowerCase();
        for (StoreStatus listing : storeStatusMapper.selectStoreStatusList(new StoreStatus())) {
            if (listing.getStatus() == null || listing.getStatus() == 2) {
                continue;
            }
            try {
                String probePlatform = only == null ? listing.getPlatform() : appPlatform(listing);
                if (only == null || only.equals(probePlatform)) {
                    applyProbeResult(listing, probePlatform, resolveOnline(listing, probePlatform));
                }
            } catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("Package store probe failed package={}", listing.getPackageCode(), failure);
            }
        }
    }

    private void applyProbeResult(StoreStatus listing, String platform, ProbeObservation observed) {
        if (observed.online() == null) {
            return;
        }
        var result = new StoreStatus();
        if (observed.productStatus() != null && !observed.productStatus().equals(listing.getProductStatus())) {
            result.setProductStatus(observed.productStatus());
        }
        if (listing.getStatus() == 0 && observed.online()) {
            result.setStatus(1);
            result.setSuccessDate(DateUtils.getNowDate());
        } else if (listing.getStatus() == 1 && !observed.online()) {
            result.setStatus(2);
            result.setFailDate(DateUtils.getNowDate());
            result.setFailReason(observed.reason() == null || observed.reason().isBlank()
                    ? "商店页面未返回成功状态" : observed.reason());
        }
        if (result.getStatus() == null && result.getProductStatus() == null) {
            return;
        }
        boolean delisted = Integer.valueOf(2).equals(result.getStatus());
        String storeName = "ios".equalsIgnoreCase(platform) ? "App Store" : "GP";
        int updated = delisted
                ? delistMail.recordTransition(listing, storeName + "下架",
                        () -> storeStatusMapper.updateStoreProbeResult(listing, result))
                : storeStatusMapper.updateStoreProbeResult(listing, result);
        if (updated == 0 || result.getStatus() == null) {
            return;
        }
        org.slf4j.LoggerFactory.getLogger(getClass()).info("Store transition package={} status={}->{} reason={}",
                listing.getPackageCode(), listing.getStatus(), result.getStatus(), result.getFailReason());
        if (delisted) {
            return;
        }
        String subject = storeName + "上架";
        String extraRecipient = listing.getSuccessEmail();
        var recipients = new StringBuilder(settings.getStoreRecipients());
        if (extraRecipient != null && !extraRecipient.isEmpty()) {
            recipients.append(recipients.isEmpty() ? "" : ",").append(extraRecipient);
        }
        sendTransitionEmail(recipients.toString(), subject, listing.getStoreUrl());
    }

    /** Application management is the platform source. A missing app keeps the store row's own platform. */
    private String appPlatform(StoreStatus row) {
        String stored = row.getPlatform() == null || row.getPlatform().isBlank() ? "android" : row.getPlatform().trim().toLowerCase();
        if (appManagerMapper == null || row.getPackageCode() == null || row.getPackageCode().isBlank()) return stored;
        AppManager exact = appManagerMapper.selectAppManagerByPlatformAndPackage(stored, row.getPackageCode());
        AppManager app = exact;
        if (app == null) {
            AppManager android = "android".equals(stored) ? null : appManagerMapper.selectAppManagerByPlatformAndPackage("android", row.getPackageCode());
            AppManager ios = "ios".equals(stored) ? null : appManagerMapper.selectAppManagerByPlatformAndPackage("ios", row.getPackageCode());
            if (android != null && ios == null) app = android;
            else if (ios != null && android == null) app = ios;
        }
        if (app == null || app.getPlatform() == null || app.getPlatform().isBlank()) return stored;
        return app.getPlatform().trim().toLowerCase();
    }

    private ProbeObservation resolveOnline(StoreStatus storeStatus, String platform) {
        if (platform == null || platform.isEmpty() || "android".equalsIgnoreCase(platform)) {
            try {
                StoreProbePort.Result result = probe.getStatus(storeStatus.getStoreUrl());
                if (result == null) return new ProbeObservation(null, null);
                return new ProbeObservation(result.online(), result.online() ? null : result.reason());
            } catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("Play store probe failed package={}", storeStatus.getPackageCode(), failure);
                return new ProbeObservation(null, null);
            }
        }
        if ("ios".equalsIgnoreCase(platform)) {
            String appleAppId = storeStatus.getAppleAppId();
            if (appleAppId == null || appleAppId.isBlank()) return new ProbeObservation(null, null);
            if (!appleAppId.matches("\\d+")) {
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("iOS store probe skipped, invalid apple app id package={} appleAppId={}", storeStatus.getPackageCode(), appleAppId);
                return new ProbeObservation(null, null);
            }
            String region = storeStatus.getStoreRegion();
            if (region == null || region.isEmpty()) {
                region = "us";
            }
            try {
                String lookupUrl = "https://itunes.apple.com/lookup?id=" + appleAppId + "&country=" + region;
                var reply = http.exchange("GET", lookupUrl, null, ITUNES_HEADERS);
                if (!reply.success()) {
                    org.slf4j.LoggerFactory.getLogger(getClass()).warn("iOS store probe lookup failed package={} status={}", storeStatus.getPackageCode(), reply.status());
                    return new ProbeObservation(null, null);
                }
                Integer resultCount = parseResultCount(reply.body());
                if (resultCount == null) {
                    org.slf4j.LoggerFactory.getLogger(getClass()).warn("iOS store probe lookup missing resultCount package={}", storeStatus.getPackageCode());
                    return new ProbeObservation(null, null);
                }
                if (resultCount >= 1) {
                    return new ProbeObservation(true, null, preorder(reply.body()) ? "预购" : "已上架");
                }
                return new ProbeObservation(false, StoreDelistReason.itunesMiss(region),
                        storeStatus.getStatus() == 1 ? "已下架" : "待上架");
            } catch (RuntimeException failure) {
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("iOS store probe failed package={}", storeStatus.getPackageCode(), failure);
                return new ProbeObservation(null, null);
            }
        }
        org.slf4j.LoggerFactory.getLogger(getClass()).warn("Store probe skipped, unknown platform package={} platform={}", storeStatus.getPackageCode(), platform);
        return new ProbeObservation(null, null);
    }

    private static boolean preorder(String body) {
        return body != null && body.replace(" ", "").contains("\"isPreorder\":true");
    }

    private static Integer parseResultCount(String body) {
        if (body == null) {
            return null;
        }
        Matcher matcher = ITUNES_RESULT_COUNT.matcher(body);
        if (!matcher.find()) {
            return null;
        }
        return Integer.parseInt(matcher.group(1));
    }

    private void sendTransitionEmail(String recipients, String subject, String body) {
        try {
            mail.sendEmail(recipients, subject, body);
        } catch (RuntimeException failure) {
            // The source mail helper reports failure and continues with subsequent packages.
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("Package store transition email failed", failure);
        }
    }
}
