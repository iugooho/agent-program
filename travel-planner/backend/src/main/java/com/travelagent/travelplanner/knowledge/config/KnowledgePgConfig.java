package com.travelagent.travelplanner.knowledge.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 知识图谱数据源：PG 库 {@code tripstar_kg}，与业务库（H2 / MySQL）两套独立。
 *
 * <p>为什么单独一个池：图谱是"知识层"，节点边改得比业务表勤，
 * 且要 jsonb、double precision 这类 MySQL 兼容模式（本地 H2）撑不住的字段。
 * 本地 H2 每次重启清空，把图谱放这里也能让攒下来的图不丢。</p>
 *
 * <p>注意：这里刻意<b>不注册 DataSource 类型的 bean</b>。只要容器里出现任何一个
 * DataSource，Spring Boot 就不再自动配置业务库那个，Flyway 会直接连到 PG 上
 * 报 "Unsupported Database: PostgreSQL"。所以池子包在 {@link KgDataSourceHolder}
 * 里，只把 JdbcTemplate 交出去。</p>
 */
@Configuration
public class KnowledgePgConfig {

    /**
     * 图谱连接池持有者，只给 JdbcTemplate 用，不当作 DataSource bean 暴露。
     */
    public static class KgDataSourceHolder implements DisposableBean {

        private final HikariDataSource dataSource;

        /**
         * 建池。
         *
         * @param url 连接串
         * @param username 用户名
         * @param password 密码
         */
        public KgDataSourceHolder(String url, String username, String password) {
            HikariConfig config = new HikariConfig();
            config.setJdbcUrl(url);
            config.setUsername(username);
            config.setPassword(password);
            config.setPoolName("kg-pg");
            config.setMaximumPoolSize(4);
            config.setMinimumIdle(1);
            config.setConnectionTimeout(3000);
            // PG 没起来时别让整个后端启动失败：图谱接口报错，规划主链路照常用
            config.setInitializationFailTimeout(-1);
            this.dataSource = new HikariDataSource(config);
        }

        /**
         * 连接池。
         *
         * @return 池
         */
        public HikariDataSource getDataSource() {
            return dataSource;
        }

        @Override
        public void destroy() {
            dataSource.close();
        }
    }

    /**
     * 图谱连接池。
     *
     * @param url PG 连接串
     * @param username 用户名
     * @param password 密码
     * @return 持有者
     */
    @Bean(name = "kgDataSourceHolder", destroyMethod = "destroy")
    public KgDataSourceHolder kgDataSourceHolder(
            @Value("${app.knowledge.pg.url:jdbc:postgresql://127.0.0.1:5434/tripstar_kg}") String url,
            @Value("${app.knowledge.pg.username:postgres}") String username,
            @Value("${app.knowledge.pg.password:}") String password) {
        return new KgDataSourceHolder(url, username, password);
    }

    /**
     * 图谱查询用的 JdbcTemplate。
     *
     * @param holder 连接池持有者
     * @return JdbcTemplate
     */
    @Bean(name = "kgJdbcTemplate")
    public JdbcTemplate kgJdbcTemplate(@Qualifier("kgDataSourceHolder") KgDataSourceHolder holder) {
        return new JdbcTemplate(holder.getDataSource());
    }
}
