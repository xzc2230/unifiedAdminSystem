# Request Log Country Name Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Store the Geo response's country name directly in every new request log while preserving country-code-based business decisions and historical log display compatibility.

**Architecture:** Add one focused formatter to `PackageCountryRegions` that converts a Geo result plus IP into the persisted request-log value. Route every `AppLog.setReqIp` writer through it, while leaving `accessCode`, `geoCode`, `matches`, and `displayReqIp` responsible for their existing business and historical-display behavior.

**Tech Stack:** Java 17, Spring Boot, JUnit 5, Mockito, Maven, ClickHouse string persistence.

## Global Constraints

- Do not add another Geo HTTP request.
- Do not change ClickHouse schema or historical rows.
- Do not modify the frontend.
- Do not change whitelist, US/provider risk checks, or regional-link selection.
- Country-name language remains exactly what the configured Geo provider returns.
- Historical `(countryCode)ip` values must continue to display through the existing dictionary conversion.

---

### Task 1: Central request-log IP formatter

**Files:**
- Modify: `upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/main/java/org/jeecg/modules/packagemanagement/application/apps/support/PackageCountryRegions.java`
- Test: `upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/test/java/org/jeecg/modules/packagemanagement/PackageCountryRegionsTest.java`

**Interfaces:**
- Consumes: Geo result `Map<String, String>` containing optional `country` and `countryCode`, plus nullable IP text.
- Produces: `PackageCountryRegions.requestLogIp(Map<String, String> geo, String ip): String`.

- [ ] **Step 1: Write the failing formatter test**

Add to `PackageCountryRegionsTest`:

```java
@Test void requestLogIpStoresProviderCountryNameWithoutChangingAccessCode() {
    var geo = Map.of("country", "Brazil", "countryCode", "BR", "status", "false");
    assertEquals("(Brazil)203.0.113.8", PackageCountryRegions.requestLogIp(geo, "203.0.113.8"));
    assertEquals("br", PackageCountryRegions.accessCode(geo));
    assertEquals("(br)203.0.113.8", PackageCountryRegions.requestLogIp(
            Map.of("countryCode", "br"), "203.0.113.8"));
    assertEquals("203.0.113.8", PackageCountryRegions.requestLogIp(Map.of(), "203.0.113.8"));
    assertEquals("(本地)", PackageCountryRegions.requestLogIp(
            Map.of("country", "本地", "countryCode", "本地"), null));
}
```

- [ ] **Step 2: Run the focused test and verify RED**

Run from `upstream/JeecgBoot/jeecg-boot`:

```powershell
mvn -pl jeecg-boot-module/jeecg-module-package -am -Dtest=PackageCountryRegionsTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Expected: compilation failure because `requestLogIp(Map<String,String>, String)` does not exist.

- [ ] **Step 3: Implement the minimal formatter**

Add to `PackageCountryRegions`:

```java
/** Persist the provider country name with the request IP; codes are only a missing-name fallback. */
public static String requestLogIp(Map<String, String> geo, String ip) {
    String address = ip == null ? "" : ip;
    String country = geo == null ? "" : Objects.toString(geo.get("country"), "").trim();
    if (country.isEmpty() && geo != null) {
        country = Objects.toString(geo.get("countryCode"), "").trim();
    }
    return country.isEmpty() ? address : "(" + country + ")" + address;
}
```

- [ ] **Step 4: Run the focused test and verify GREEN**

Run the Step 2 command again.

Expected: `PackageCountryRegionsTest` passes with zero failures.

- [ ] **Step 5: Commit the formatter and test**

```powershell
git add -- upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/main/java/org/jeecg/modules/packagemanagement/application/apps/support/PackageCountryRegions.java upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/test/java/org/jeecg/modules/packagemanagement/PackageCountryRegionsTest.java
git commit -m "feat(package): format request logs with country names"
```

---

### Task 2: Route every request-log writer through the formatter

**Files:**
- Modify: `upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/main/java/org/jeecg/modules/packagemanagement/application/apps/impl/ClientServiceImpl.java`
- Modify: `upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/main/java/org/jeecg/modules/packagemanagement/application/apps/risk/app2/App2ClientService.java`
- Modify: `upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/main/java/org/jeecg/modules/packagemanagement/controller/publicapi/AppAttributionResolveFilter.java`
- Test: `upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/test/java/org/jeecg/modules/packagemanagement/PackageProtocolTest.java`
- Test: `upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/test/java/org/jeecg/modules/packagemanagement/PackageFourPathTest.java`
- Test: `upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/test/java/org/jeecg/modules/packagemanagement/AppAttributionResolveLogTest.java`

**Interfaces:**
- Consumes: `PackageCountryRegions.requestLogIp(Map<String, String>, String)` from Task 1.
- Produces: all newly persisted `AppLog.reqIp` values as `(provider country name)ip`; existing business variables and country codes remain unchanged.

- [ ] **Step 1: Change integration expectations first**

Update only saved-log assertions, keeping returned business country-code assertions unchanged:

```java
// PackageProtocolTest and PackageFourPathTest, whose Geo fixture country is 中国:
assertEquals("(中国)192.0.2.1", saved.getValue().getReqIp());

// PackageProtocolTest appOne saved rows:
assertTrue(saved.getAllValues().stream()
        .allMatch(row -> "(中国)192.0.2.1".equals(row.getReqIp())));

// AppAttributionResolveLogTest, whose fixture must contain country=Singapore:
assertEquals("(Singapore)1.2.3.4", row.getReqIp());
```

Ensure the attribution Geo fixture is:

```java
Map.of("country", "Singapore", "countryCode", "sg", "status", "false")
```

- [ ] **Step 2: Run focused integration tests and verify RED**

Run from `upstream/JeecgBoot/jeecg-boot`:

```powershell
mvn -pl jeecg-boot-module/jeecg-module-package -am -Dtest=PackageProtocolTest,PackageFourPathTest,AppAttributionResolveLogTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Expected: saved request IP assertions fail because production writers still persist country codes.

- [ ] **Step 3: Replace all production log formatting calls**

For every `AppLog.setReqIp` writer with an available Geo result map, use:

```java
appLog.setReqIp(PackageCountryRegions.requestLogIp(geoInfo, ipAddress));
```

or, where the existing map variable is named `cityNameByIp`:

```java
appLog.setReqIp(PackageCountryRegions.requestLogIp(cityNameByIp, ipAddress));
```

In `AppAttributionResolveFilter`, preserve the located map and use:

```java
row.setReqIp(PackageCountryRegions.requestLogIp(located, ip));
```

Do not replace or repurpose variables used by `accessCode`, `geoCode`, `matches`, provider checks, response `cityCode`, or `regionalLink`.

- [ ] **Step 4: Prove no direct country-prefix writers remain**

Run:

```powershell
rg -n 'setReqIp\("\("|setReqIp\("\(" \+' upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/main/java
```

Expected: no production matches.

- [ ] **Step 5: Run the focused integration tests and verify GREEN**

Run the Step 2 command again.

Expected: all three focused test classes pass with zero failures.

- [ ] **Step 6: Run historical-display regression tests**

Run from `upstream/JeecgBoot/jeecg-boot`:

```powershell
mvn -pl jeecg-boot-module/jeecg-module-package -am -Dtest=PackageCountryRegionsTest,PackageDevFieldAndRiskTest -Dsurefire.failIfNoSpecifiedTests=false test
```

Expected: country names remain unchanged when no matching dictionary entry exists, while historical `(br)`, `(us)`, and `(sg)` values still convert through the dictionary.

- [ ] **Step 7: Run the complete package-module test suite**

Run from `upstream/JeecgBoot/jeecg-boot`:

```powershell
mvn -pl jeecg-boot-module/jeecg-module-package -am test
```

Expected: Maven exits with code 0 and reports zero test failures/errors.

- [ ] **Step 8: Commit writer changes and regression tests**

```powershell
git add -- upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/main/java/org/jeecg/modules/packagemanagement/application/apps/impl/ClientServiceImpl.java upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/main/java/org/jeecg/modules/packagemanagement/application/apps/risk/app2/App2ClientService.java upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/main/java/org/jeecg/modules/packagemanagement/controller/publicapi/AppAttributionResolveFilter.java upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/test/java/org/jeecg/modules/packagemanagement/PackageProtocolTest.java upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/test/java/org/jeecg/modules/packagemanagement/PackageFourPathTest.java upstream/JeecgBoot/jeecg-boot/jeecg-boot-module/jeecg-module-package/src/test/java/org/jeecg/modules/packagemanagement/AppAttributionResolveLogTest.java
git commit -m "feat(package): persist request log country names"
```
