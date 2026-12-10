package com.homestay.pms_backend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Dedicated least-privilege finalization credentials. These MUST NOT reuse pms_app,
 * pms_admin, authentication or finance-administration credentials.
 */
@ConfigurationProperties(prefix = "reconciliation.datasource")
public class ReconciliationDataSourceProperties {
    private boolean enabled = false;
    private String url;
    private String username = "pms_recon";
    private String password;

    public void validate() {
        if (!enabled) {
            throw new IllegalStateException("Reconciliation finalization datasource is disabled.");
        }
        if (url == null || !url.startsWith("jdbc:postgresql://")) {
            throw new IllegalStateException("reconciliation.datasource.url must be a PostgreSQL JDBC URL.");
        }
        if (!"pms_recon".equals(username)) {
            throw new IllegalStateException("Reconciliation finalization requires the dedicated pms_recon database role.");
        }
        if (password == null || password.isBlank()) {
            throw new IllegalStateException("Missing RECONCILIATION_DATASOURCE_PASSWORD.");
        }
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
}
