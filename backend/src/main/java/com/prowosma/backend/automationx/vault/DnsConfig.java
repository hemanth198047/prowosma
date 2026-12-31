package com.prowosma.backend.automationx.vault;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class DnsConfig {
    @Bean public OutboundHttp.Dns outboundDns() { return java.net.InetAddress::getAllByName; }
}
