package org.jeecg.modules.packagemanagement.application.apps.impl;

import org.jeecg.modules.packagemanagement.application.legacy.DateUtils;


import org.jeecg.modules.packagemanagement.domain.app.AppManager;
import org.jeecg.modules.packagemanagement.infrastructure.persistence.mapper.AppManagerMapper;
import org.jeecg.modules.packagemanagement.application.apps.IAppManagerService;
import org.jeecg.modules.packagemanagement.domain.store.StoreStatus;
import org.jeecg.modules.packagemanagement.infrastructure.persistence.mapper.StoreStatusMapper;
import org.jeecg.modules.packagemanagement.application.store.StoreListing;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 【请填写功能名称】Service业务层处理
 *
 * @author ruoyi
 * @date 2023-10-19
 */
@Service
public class AppManagerServiceImpl implements IAppManagerService {
    @Autowired
    private AppManagerMapper appManagerMapper;
    @Autowired
    private StoreStatusMapper storeStatusMapper;
    @Autowired(required=false)
    private org.jeecg.modules.packagemanagement.application.apps.support.AppManagerCache cache;
    private void refresh(String code){if(cache!=null)cache.refresh(code);}

    /**
     * 查询【请填写功能名称】
     *
     * @param id 【请填写功能名称】主键
     * @return 【请填写功能名称】
     */
    @Override
    public AppManager selectAppManagerById(Long id) {
        return appManagerMapper.selectAppManagerById(id);
    }

    @Override
    public AppManager selectAppManagerByPackageName(String packageName) {
        if(packageName==null||packageName.isBlank())return null;
        String normalized=packageName.trim();
        AppManager row=appManagerMapper.selectAppManagerByPackageName(normalized);
        refresh(normalized);return row;
    }

    @Override
    public AppManager selectAppManagerByPlatformAndPackage(String platform, String packageCode) {
        return appManagerMapper.selectAppManagerByPlatformAndPackage(platform, packageCode);
    }

    /**
     * 查询【请填写功能名称】列表
     *
     * @param appManager 【请填写功能名称】
     * @return 【请填写功能名称】
     */
    @Override
    public List<AppManager> selectAppManagerList(AppManager appManager) {

        return appManagerMapper.selectAppManagerList(appManager);
    }

    /**
     * 新增【请填写功能名称】
     *
     * @param appManager 【请填写功能名称】
     * @return 结果
     */
    @Override
    @Transactional
    public int insertAppManager(AppManager appManager) {

        appManager.setAreas(org.jeecg.modules.packagemanagement.application.apps.support.PackageCountryRegions.normalizeAreas(appManager.getAreas()));
        appManager.setBlockedProviders(org.jeecg.modules.packagemanagement.application.apps.support.BlockedProviders.normalize(appManager.getBlockedProviders()));
        if(appManager.getPackageCode()!=null)appManager.setPackageCode(appManager.getPackageCode().trim());
        StoreListing.normalize(appManager);
        assignApplicationCode(appManager);
        AppManager appManager1 = appManagerMapper.selectAppManagerByPlatformAndPackage(appManager.getPlatform(), appManager.getPackageCode());
        if (appManager1 != null) {
            return -1;
        } else {
            syncStore(appManager, null, false);
            java.util.Date created = DateUtils.getNowDate();
            appManager.setCreateDate(created);
            if (appManager.getUpdateDate() == null) {
                appManager.setUpdateDate(created);
            }
            if (appManager.getWhetherRestrict() == null) {
                appManager.setWhetherRestrict(0);
            }
            if (appManager.getWhetherUs() == null) {
                appManager.setWhetherUs(0);
            }
            int count=appManagerMapper.insertAppManager(appManager);refresh(appManager.getPackageCode());return count;
        }
    }

    /**
     * 修改【请填写功能名称】
     *
     * @param appManager 【请填写功能名称】
     * @return 结果
     */
    @Override
    public int updateAppManager(AppManager appManager) {

        appManager.setAreas(org.jeecg.modules.packagemanagement.application.apps.support.PackageCountryRegions.normalizeAreas(appManager.getAreas()));
        appManager.setBlockedProviders(org.jeecg.modules.packagemanagement.application.apps.support.BlockedProviders.normalize(appManager.getBlockedProviders()));
        if(appManager.getPackageCode()!=null)appManager.setPackageCode(appManager.getPackageCode().trim());
        AppManager previous = appManager.getId() == null ? null : appManagerMapper.selectAppManagerById(appManager.getId());
        if (previous != null && appManager.getAppleAppId() == null && "ios".equals(previous.getPlatform())) {
            appManager.setAppleAppId(previous.getAppleAppId());
        }
        StoreListing.normalize(appManager);
        boolean identityChanged = false;
        if (previous != null) {
            if (previous.getPlatform() == null || previous.getPlatform().isBlank()) {
                previous.setPlatform("android");
            }
            identityChanged = StoreListing.identityChanged(previous, appManager);
            AppManager clash = appManagerMapper.selectAppManagerByPlatformAndPackage(appManager.getPlatform(), appManager.getPackageCode());
            if (clash != null && !clash.getId().equals(appManager.getId())) {
                throw new org.jeecg.modules.packagemanagement.exception.PackageFailure(400, "同平台包名已存在");
            }
        }
        syncStore(appManager, previous, identityChanged);
        appManager.setUpdateDate(DateUtils.getNowDate());
        appManager.setCreateDate(DateUtils.getNowDate());

        int count = appManagerMapper.updateAppManager(appManager);
        if ("android".equals(appManager.getPlatform()) && identityChanged) {
            appManagerMapper.clearAppManagerAppleStoreIdentity(appManager.getId());
        }
        refresh(appManager.getPackageCode());
        if (previous != null && previous.getPackageCode() != null && !previous.getPackageCode().equals(appManager.getPackageCode())) {
            refresh(previous.getPackageCode());
        }
        return count;
    }

    private void assignApplicationCode(AppManager app) {
        String requested = app.getApplicationCode() == null ? "" : app.getApplicationCode().trim();
        if (org.jeecg.modules.packagemanagement.application.apps.support.AppApplicationCodes.valid(requested)
                && appManagerMapper.selectAppManagerByApplicationCode(requested) == null) {
            app.setApplicationCode(requested);
            return;
        }
        String code;
        do {
            code = org.jeecg.modules.packagemanagement.application.apps.support.AppApplicationCodes.next();
        } while (appManagerMapper.selectAppManagerByApplicationCode(code) != null);
        app.setApplicationCode(code);
    }

    private void syncStore(AppManager app, AppManager previous, boolean identityChanged) {
        StoreStatus storeStatus = storeStatusMapper.selectStoreStatusByPlatformAndPackage(app.getPlatform(), app.getPackageCode());
        if (storeStatus == null && previous != null) {
            String oldPlatform = previous.getPlatform() == null || previous.getPlatform().isBlank() ? "android" : previous.getPlatform();
            if (!oldPlatform.equals(app.getPlatform()) || !java.util.Objects.equals(previous.getPackageCode(), app.getPackageCode())) {
                storeStatus = storeStatusMapper.selectStoreStatusByPlatformAndPackage(oldPlatform, previous.getPackageCode());
            }
        }
        if (storeStatus == null) {
            StoreStatus ss = new StoreStatus();
            ss.setStatus(0);
            ss.setPackageCode(app.getPackageCode());
            ss.setPlatform(app.getPlatform());
            if ("ios".equals(app.getPlatform())) {
                ss.setAppleAppId(app.getAppleAppId());
                ss.setStoreRegion(app.getStoreRegion());
            }
            ss.setCreateDate(DateUtils.getNowDate());
            ss.setStoreUrl(StoreListing.url(app));
            storeStatusMapper.insertStoreStatus(ss);
        } else if (identityChanged) {
            storeStatus.setPackageCode(app.getPackageCode());
            storeStatus.setPlatform(app.getPlatform());
            storeStatus.setStatus(0);
            storeStatus.setStoreUrl(StoreListing.url(app));
            if ("android".equals(app.getPlatform())) {
                storeStatus.setAppleAppId(null);
                storeStatus.setStoreRegion(null);
            } else {
                storeStatus.setAppleAppId(app.getAppleAppId());
                storeStatus.setStoreRegion(app.getStoreRegion());
            }
            storeStatusMapper.resetStoreListing(storeStatus);
        } else if ("ios".equals(app.getPlatform()) && app.getAppleAppId() != null) {
            String storedAppleId = storeStatus.getAppleAppId();
            boolean missingStoreDetails = !StringUtils.hasText(storeStatus.getStoreRegion())
                    || !StringUtils.hasText(storeStatus.getStoreUrl());
            if (!StringUtils.hasText(storedAppleId) || (app.getAppleAppId().equals(storedAppleId) && missingStoreDetails)) {
                StoreStatus patch = new StoreStatus();
                patch.setId(storeStatus.getId());
                patch.setAppleAppId(app.getAppleAppId());
                patch.setStoreRegion(app.getStoreRegion());
                patch.setStoreUrl(StoreListing.url(app));
                storeStatusMapper.updateStoreStatus(patch);
            }
        }
    }

    /**
     * 批量删除【请填写功能名称】
     *
     * @param ids 需要删除的【请填写功能名称】主键
     * @return 结果
     */
    @Override
    public int deleteAppManagerByIds(Long[] ids) {
        var codes=java.util.Arrays.stream(ids).map(appManagerMapper::selectAppManagerById).filter(java.util.Objects::nonNull).map(AppManager::getPackageCode).toList();
        int count=appManagerMapper.deleteAppManagerByIds(ids);codes.forEach(this::refresh);return count;
    }

    /**
     * 删除【请填写功能名称】信息
     *
     * @param id 【请填写功能名称】主键
     * @return 结果
     */
    @Override
    public int deleteAppManagerById(Long id) {
        return deleteAppManagerByIds(new Long[]{id});
    }

    @Override
    public int transferAppManagerById(String id, Integer userId, String userName) {
        int count=appManagerMapper.transferAppManagerById(id, userId, userName);
        refresh(id);return count;
    }

}
