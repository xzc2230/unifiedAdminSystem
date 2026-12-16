package org.jeecg.modules.packagemanagement.job;

import org.jeecg.common.util.SpringContextUtils;
import org.jeecg.modules.packagemanagement.application.store.IStoreStatusService;
import org.jeecg.modules.packagemanagement.application.store.StoreDelistMailService;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class PackageStoreJob implements Job {
    private static final Logger LOG = LoggerFactory.getLogger(PackageStoreJob.class);
    private final IStoreStatusService service;
    private final StoreDelistMailService notifications;

    public PackageStoreJob() {
        this(null, null);
    }

    public PackageStoreJob(IStoreStatusService service) {
        this(service, null);
    }

    public PackageStoreJob(IStoreStatusService service, StoreDelistMailService notifications) {
        this.service = service;
        this.notifications = notifications;
    }

    public void ryGetStatus() {
        probe(null);
    }

    protected void probe(String platform) {
        var target = service != null ? service : SpringContextUtils.getBean(IStoreStatusService.class);
        var queue = service == null ? SpringContextUtils.getBean(StoreDelistMailService.class) : notifications;
        try {
            if (platform == null || platform.isBlank()) {
                target.getStatus();
            } else {
                target.getStatus(platform);
            }
        } finally {
            if (queue != null) {
                try {
                    queue.sendDue();
                } catch (RuntimeException failure) {
                    LOG.warn("Could not process pending store delisting mail", failure);
                }
            }
        }
    }

    @Override
    public void execute(JobExecutionContext context) throws JobExecutionException {
        try {
            ryGetStatus();
        } catch (RuntimeException failure) {
            throw new JobExecutionException("Package store status check failed", failure, false);
        }
    }
}
