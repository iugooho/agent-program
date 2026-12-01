package com.travelagent.travelplanner.profile.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 画像模块配置装配。 */
@Configuration
@EnableConfigurationProperties(ProfileProperties.class)
public class ProfileConfiguration {
}
