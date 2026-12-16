package com.jep.condors.backtest.chain;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "thetadata")
public class ThetaDataProperties {

    private String host = "localhost";
    private int port = 25503;
    private boolean enabled = false;

    public String getBaseUrl() {
        return "http://" + host + ":" + port;
    }

    public String getHost() { return host; }
    public void setHost(String host) { this.host = host; }

    public int getPort() { return port; }
    public void setPort(int port) { this.port = port; }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
}
