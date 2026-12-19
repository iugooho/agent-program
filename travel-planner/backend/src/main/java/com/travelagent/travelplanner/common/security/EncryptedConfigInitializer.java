package com.travelagent.travelplanner.common.security;

import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.env.CompositePropertySource;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;

/**
 * 启动期把环境属性源替换为解密包装器，使 yml / properties 中带 {@code ENC(...)}
 * 的敏感配置在注入前完成解密。
 *
 * <p>主密钥来自 {@code app.config.master-key}（通常由环境变量 {@code APP_CONFIG_MASTER_KEY}
 * 提供），未配置主密钥时不做任何包装，明文配置与历史行为保持不变。</p>
 *
 * <p>为什么用 {@link ApplicationContextInitializer} 而不是 {@code EnvironmentPostProcessor}：
 * 后者在 {@code EnvironmentPrepared} 事件中执行，排在其后的内置后处理器
 * （如 SpringBootTestRandomPortEnvironmentPostProcessor）会把指定的属性源强转成
 * {@code MapPropertySource}，包装后类型变化会破坏它们；初始化器在全部后处理器之后、
 * Bean 创建之前运行，此时替换属性源不会影响任何内置后处理器，占位符解析与
 * {@code @ConfigurationProperties} 绑定拿到的都是解密后的明文。</p>
 */
public class EncryptedConfigInitializer
        implements ApplicationContextInitializer<ConfigurableApplicationContext>, Ordered {

    /** 主密钥配置项。 */
    public static final String MASTER_KEY_PROPERTY = "app.config.master-key";

    /** Spring Boot 附加的配置属性源名（类型固定，不能被包装替换）。 */
    private static final String ATTACHED_CONFIGURATION_PROPERTIES = "configurationProperties";

    private static final Logger LOG = LoggerFactory.getLogger(EncryptedConfigInitializer.class);

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        ConfigurableEnvironment environment = context.getEnvironment();
        String masterKey = environment.getProperty(MASTER_KEY_PROPERTY);
        if (masterKey == null || masterKey.isBlank()) {
            LOG.info("未配置 {}，加密配置项（ENC(...)）将保持原样不解密", MASTER_KEY_PROPERTY);
            return;
        }
        if (masterKey.strip().length() < ConfigCipher.MIN_MASTER_KEY_LENGTH) {
            throw new IllegalStateException(
                    MASTER_KEY_PROPERTY + " 长度不足 " + ConfigCipher.MIN_MASTER_KEY_LENGTH + " 个字符");
        }
        MutablePropertySources sources = environment.getPropertySources();
        List<String> names = new ArrayList<>();
        for (PropertySource<?> source : sources) {
            names.add(source.getName());
        }
        int wrapped = 0;
        for (String name : names) {
            PropertySource<?> source = sources.get(name);
            if (source == null || source instanceof EncryptedPropertySource
                    || source instanceof CompositePropertySource
                    || ATTACHED_CONFIGURATION_PROPERTIES.equals(name)) {
                continue;
            }
            sources.replace(name, new EncryptedPropertySource(name, source, masterKey.strip()));
            wrapped++;
        }
        LOG.info("已为 {} 个属性源启用 ENC(...) 解密", wrapped);
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
