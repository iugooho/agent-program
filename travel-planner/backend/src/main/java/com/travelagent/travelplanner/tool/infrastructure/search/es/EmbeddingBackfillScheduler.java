package com.travelagent.travelplanner.tool.infrastructure.search.es;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 向量缺失补偿任务。
 *
 * <p>Canal 增量同步会把 MySQL 行整篇覆盖进 ES，而 adapter 的映射里没有 embedding 字段，
 * 于是任何被 UPDATE 过的景区都会丢掉向量、从语义检索里消失。这里定时扫一遍
 * 「没有 embedding 的文档」并调用后端同一套编码器补回来，保证语义检索与全量索引一致。</p>
 */
@Component
@ConditionalOnProperty(prefix = "app.search.es", name = "enabled", havingValue = "true")
public class EmbeddingBackfillScheduler {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingBackfillScheduler.class);

    private final ElasticsearchSearchFacade facade;
    private final int batchSize;

    /**
     * 构造补偿任务。
     *
     * @param facade    ES 检索实现
     * @param batchSize 每轮最多处理的缺失向量文档数
     */
    public EmbeddingBackfillScheduler(
            ElasticsearchSearchFacade facade,
            @Value("${app.search.es.embedding-backfill-batch:50}") int batchSize) {
        this.facade = facade;
        this.batchSize = batchSize;
    }

    /**
     * 定时补齐缺失的向量。
     */
    @Scheduled(
            initialDelayString = "${app.search.es.embedding-backfill-initial-delay-ms:30000}",
            fixedDelayString = "${app.search.es.embedding-backfill-millis:60000}")
    public void backfillMissingEmbeddings() {
        int updated = facade.backfillMissingEmbeddings(batchSize);
        if (updated > 0) {
            log.info("向量补偿完成: updated={}", updated);
        }
    }
}
