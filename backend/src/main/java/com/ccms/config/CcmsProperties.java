package com.ccms.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "ccms")
public class CcmsProperties {
    private Jwt jwt = new Jwt();
    private Storage storage = new Storage();
    private Bootstrap bootstrap = new Bootstrap();
    private Device device = new Device();
    private Cors cors = new Cors();

    public Jwt getJwt() { return jwt; }
    public void setJwt(Jwt jwt) { this.jwt = jwt; }
    public Storage getStorage() { return storage; }
    public void setStorage(Storage storage) { this.storage = storage; }
    public Bootstrap getBootstrap() { return bootstrap; }
    public void setBootstrap(Bootstrap bootstrap) { this.bootstrap = bootstrap; }
    public Device getDevice() { return device; }
    public void setDevice(Device device) { this.device = device; }
    public Cors getCors() { return cors; }
    public void setCors(Cors cors) { this.cors = cors; }

    public static class Jwt {
        private String secret = "";
        private long accessTokenTtlSeconds = 900;
        private long refreshTokenTtlSeconds = 2592000;

        public String getSecret() { return secret; }
        public void setSecret(String secret) { this.secret = secret; }
        public long getAccessTokenTtlSeconds() { return accessTokenTtlSeconds; }
        public void setAccessTokenTtlSeconds(long v) { this.accessTokenTtlSeconds = v; }
        public long getRefreshTokenTtlSeconds() { return refreshTokenTtlSeconds; }
        public void setRefreshTokenTtlSeconds(long v) { this.refreshTokenTtlSeconds = v; }
    }

    public static class Storage {
        private String localDir = "./ccms-recordings-storage";
        private String containerLabel = "local-disk";
        private long signedUploadTtlMinutes = 15;

        public String getLocalDir() { return localDir; }
        public void setLocalDir(String localDir) { this.localDir = localDir; }
        public String getContainerLabel() { return containerLabel; }
        public void setContainerLabel(String containerLabel) { this.containerLabel = containerLabel; }
        public long getSignedUploadTtlMinutes() { return signedUploadTtlMinutes; }
        public void setSignedUploadTtlMinutes(long signedUploadTtlMinutes) { this.signedUploadTtlMinutes = signedUploadTtlMinutes; }
    }

    public static class Bootstrap {
        private String adminEmail = "";
        private String adminPassword = "";
        private String adminName = "System Super Admin";

        public String getAdminEmail() { return adminEmail; }
        public void setAdminEmail(String v) { this.adminEmail = v; }
        public String getAdminPassword() { return adminPassword; }
        public void setAdminPassword(String v) { this.adminPassword = v; }
        public String getAdminName() { return adminName; }
        public void setAdminName(String v) { this.adminName = v; }
    }

    public static class Device {
        private long activeHeartbeatWindowMinutes = 30;

        public long getActiveHeartbeatWindowMinutes() { return activeHeartbeatWindowMinutes; }
        public void setActiveHeartbeatWindowMinutes(long v) { this.activeHeartbeatWindowMinutes = v; }
    }

    public static class Cors {
        private String allowedOrigins = "*";

        public String getAllowedOrigins() { return allowedOrigins; }
        public void setAllowedOrigins(String allowedOrigins) { this.allowedOrigins = allowedOrigins; }
    }
}
