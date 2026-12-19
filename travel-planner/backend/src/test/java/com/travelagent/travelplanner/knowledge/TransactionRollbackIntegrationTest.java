package com.travelagent.travelplanner.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 事务回滚策略集成验证：同一事务里先写数据库、随后失败，MySQL InnoDB 不留下半成品。 */
@SpringBootTest
@ActiveProfiles("local")
class TransactionRollbackIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void rollsBackEarlierWriteWhenLaterStepFails() {
        String key = "test:transaction:rollback";
        jdbc.update("DELETE FROM kg_node WHERE node_key = ?", key);
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO kg_node (node_key, name, type, aliases, source)
                    VALUES (?, 'rollback-probe', 'TEST', '[]', 'test')
                    """, key);
            throw new IllegalStateException("模拟后续步骤失败");
        })).isInstanceOf(IllegalStateException.class);

        Integer remaining = jdbc.queryForObject(
                "SELECT COUNT(*) FROM kg_node WHERE node_key = ?", Integer.class, key);
        assertThat(remaining).isZero();
    }
}
