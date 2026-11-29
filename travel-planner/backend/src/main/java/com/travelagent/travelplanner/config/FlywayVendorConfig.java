package com.travelagent.travelplanner.config;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.List;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.flyway.FlywayConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 按实际数据库类型挑选 Flyway 迁移脚本目录。
 *
 * <p>项目同时兼容 H2（本地开发与单元测试）和 MySQL 8（生产）。两部分 SQL 存在真实方言差异：
 * MySQL 的空间索引（POINT + SPATIAL INDEX）、ngram 全文索引在 H2 上无法执行，而 H2 的内存库
 * 又不支持 MySQL 的部分语法。Flyway 自带的 {@code .mysql.sql} 厂商后缀规则只匹配 MySQL，
 * H2 不在它的已知厂商列表里，所以不能靠文件名区分。</p>
 *
 * <p>这里在 Flyway 初始化前读一次 JDBC 元数据的产品名，据此把 {@code locations} 收窄到
 * 对应目录，保证任何一边都不会跑错脚本。</p>
 */
@Configuration
public class FlywayVendorConfig {

    /** 通用迁移目录，桌面数据库与 MySQL 都能执行。 */
    static final String BASE_LOCATION = "classpath:db/migration";

    /** MySQL 专属迁移目录，只在 MySQL 上执行。 */
    static final String MYSQL_LOCATION = "classpath:db/migration-mysql";

    private static final Logger log = LoggerFactory.getLogger(FlywayVendorConfig.class);

    /**
     * 注册 Flyway 的定制器，用它覆盖配置里的迁移目录。
     *
     * @param dataSource 当前生效的数据源
     * @return Flyway 定制器
     */
    @Bean
    public FlywayConfigurationCustomizer flywayVendorLocations(DataSource dataSource) {
        String product = detectProductName(dataSource);
        List<String> locations = isMySql(product)
                ? List.of(BASE_LOCATION, MYSQL_LOCATION)
                : List.of(BASE_LOCATION);
        log.info("Flyway 迁移目录按数据库类型确定: product={}, locations={}", product, locations);
        return configuration -> configuration.locations(locations.toArray(String[]::new));
    }

    /**
     * 判断产品名是否属于 MySQL 家族。
     *
     * @param productName JDBC 元数据里的数据库产品名
     * @return true 表示按 MySQL 处理
     */
    static boolean isMySql(String productName) {
        if (productName == null) {
            return false;
        }
        String normalized = productName.toLowerCase(java.util.Locale.ROOT);
        return normalized.contains("mysql") || normalized.contains("mariadb");
    }

    /**
     * 读一次数据库产品名，读不到时按通用目录保守处理。
     *
     * @param dataSource 当前数据源
     * @return 数据库产品名，失败时返回空串
     */
    private static String detectProductName(DataSource dataSource) {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            return metaData.getDatabaseProductName();
        } catch (SQLException ex) {
            log.warn("读取数据库产品名失败，迁移目录按通用目录处理: cause={}", ex.getMessage());
            return "";
        }
    }
}
