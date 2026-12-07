package com.travelagent.travelplanner.tool.infrastructure.search.jdbc;

import com.travelagent.travelplanner.tool.application.SearchHit;
import com.travelagent.travelplanner.tool.application.SearchQuery;
import com.travelagent.travelplanner.tool.application.SearchResult;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 连接真实 MySQL（sc_national_5a）的集成验证。
 *
 * <p>库里没有该库时自动跳过，因此在 CI 与无数据库的环境不会失败。它的作用是兜住
 * 「单元测试用代理能过、真实驱动却返回空结果」这类差异——例如占位符顺序、字符集、
 * 游标类型在真实驱动下的行为。</p>
 */
class JdbcTravelSearchFacadeMySqlIT {

    private static final String URL = "jdbc:mysql://localhost:3306/travel"
            + "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai"
            + "&useSSL=false&allowPublicKeyRetrieval=true&rewriteBatchedStatements=true";
    private static final String USER = "travel";
    private static final String PASSWORD = "Travel@123456";

    @Test
    @DisplayName("真实 MySQL：关键词 + 城市过滤必须同时返回命中与总数")
    void returnsHitsWithCityFilterOnRealMySql() throws Exception {
        DataSource dataSource = dataSource();
        Assumptions.assumeTrue(tableExists(dataSource), "本机没有 sc_national_5a.scenic_spot，跳过");

        JdbcTravelSearchFacade facade = new JdbcTravelSearchFacade(
                new TourismSearchProperties("scenic_spot", "sc_national_5a"), dataSource);

        SearchResult result = facade.searchAttractions(
                new SearchQuery("西湖", "杭州", java.util.List.of(), null, null, 1, 10));
        assertThat(result.total()).isPositive();

        assertThat(result.total()).isPositive();
        assertThat(result.hits()).hasSize((int) result.total());
        assertThat(result.hits()).extracting(SearchHit::city).containsOnly("杭州");
    }

    @Test
    @DisplayName("真实 MySQL：无城市时关键词命中数一致于总数")
    void returnsHitsWithoutCityOnRealMySql() throws Exception {
        DataSource dataSource = dataSource();
        Assumptions.assumeTrue(tableExists(dataSource), "本机没有 sc_national_5a.scenic_spot，跳过");

        JdbcTravelSearchFacade facade = new JdbcTravelSearchFacade(
                new TourismSearchProperties("scenic_spot", "sc_national_5a"), dataSource);

        SearchResult result = facade.searchAttractions(
                new SearchQuery("西湖", null, java.util.List.of(), null, null, 1, 10));

        assertThat(result.hits()).isNotEmpty();
        assertThat(result.hits()).hasSize((int) result.total());
    }

    private DataSource dataSource() {
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setUrl(URL);
        ds.setUsername(USER);
        ds.setPassword(PASSWORD);
        ds.setDriverClassName("com.mysql.cj.jdbc.Driver");
        return ds;
    }

    private boolean tableExists(DataSource dataSource) {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT COUNT(*) FROM information_schema.tables"
                             + " WHERE table_schema = 'sc_national_5a' AND table_name = 'scenic_spot'")) {
            return rs.next() && rs.getLong(1) > 0;
        } catch (Exception ex) {
            return false;
        }
    }

    @SuppressWarnings("unused")
    private static void closeQuietly(PreparedStatement statement) {
        try {
            statement.close();
        } catch (Exception ignored) {
            // 测试桩，忽略
        }
    }
}
