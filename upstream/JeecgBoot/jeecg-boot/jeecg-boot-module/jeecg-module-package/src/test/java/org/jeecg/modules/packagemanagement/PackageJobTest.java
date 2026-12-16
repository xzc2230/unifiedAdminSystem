package org.jeecg.modules.packagemanagement;

import org.junit.jupiter.api.Test;
import org.quartz.Job;
import org.jeecg.modules.packagemanagement.application.domains.IClientDomainService;
import org.jeecg.modules.packagemanagement.job.PackageAndroidStoreJob;
import org.jeecg.modules.packagemanagement.job.PackageDomainJob;
import org.jeecg.modules.packagemanagement.job.PackageIosStoreJob;
import org.jeecg.modules.packagemanagement.job.PackageStoreJob;
import org.jeecg.modules.packagemanagement.application.store.IStoreStatusService;
import org.jeecg.modules.packagemanagement.application.store.StoreDelistMailService;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PackageJobTest {
 @Test void quartzProcessesPendingDelistingMailEvenIfTheProbeFails() {
  var service=mock(IStoreStatusService.class);
  var notifications=mock(StoreDelistMailService.class);
  doThrow(new IllegalStateException("probe unavailable")).when(service).getStatus();
  var job=new PackageStoreJob(service,notifications);
  assertThrows(org.quartz.JobExecutionException.class,()->job.execute(null));
  verify(notifications).sendDue();
 }

 @Test void quartzExecutesTheMigratedStoreCheck()throws Exception{
  IStoreStatusService service=mock(IStoreStatusService.class);Object job=new PackageStoreJob(service);
  assertInstanceOf(Job.class,job);((Job)job).execute(null);verify(service).getStatus();
  assertInstanceOf(Job.class,PackageStoreJob.class.getDeclaredConstructor().newInstance());
  ((Job)new PackageAndroidStoreJob(service)).execute(null);verify(service).getStatus("android");
  ((Job)new PackageIosStoreJob(service)).execute(null);verify(service).getStatus("ios");
  assertInstanceOf(Job.class,PackageAndroidStoreJob.class.getDeclaredConstructor().newInstance());
  assertInstanceOf(Job.class,PackageIosStoreJob.class.getDeclaredConstructor().newInstance());
  IClientDomainService domains=mock(IClientDomainService.class);
  ((Job)new PackageDomainJob(domains)).execute(null);verify(domains).syncPending();
  assertInstanceOf(Job.class,PackageDomainJob.class.getDeclaredConstructor().newInstance());
 }
}
