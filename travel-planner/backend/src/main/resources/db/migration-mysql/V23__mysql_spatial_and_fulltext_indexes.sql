-- MySQL 专属的空间索引与全文索引。
--
-- 为什么单独一个迁移：H2（本地与单元测试）不支持 POINT 类型，也不支持
-- FULLTEXT ... WITH PARSER ngram，混在 V13 里会让测试环境的迁移直接失败。
-- 而 V13 已经在一个 MySQL 实例上执行过，不能再改它的内容（Flyway 校验和会失配），
-- 因此 MySQL 侧的几何列与索引放在通用迁移之后的独立版本里补齐。
--
-- 建的是生成列而不是在业务表上直接加 POINT 列：这样经纬度仍然是唯一的写入源，
-- 不会出现"坐标改了但 POINT 忘了更新"的不一致，同时又能吃到 SPATIAL 索引。
-- 注意 MySQL 限制：生成列表达式里不能调用 ST_SRID（它被视为非确定性函数），
-- 所以这里只生成 POINT，SRID 在查询侧用 ST_SRID(...) 标注，两者在 8.0 下可比较。
-- ST_Distance_Sphere 走球面公式，与 GeoCalculator 的 Haversine 口径一致。

DELIMITER $$

CREATE PROCEDURE ensure_mysql_spatial_indexes()
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = DATABASE()
          AND table_name = 'attractions'
          AND column_name = 'location'
    ) THEN
        ALTER TABLE attractions
            ADD COLUMN location POINT
                GENERATED ALWAYS AS (POINT(longitude, latitude)) STORED NOT NULL;
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.statistics
        WHERE table_schema = DATABASE()
          AND table_name = 'attractions'
          AND index_name = 'idx_attractions_location'
    ) THEN
        ALTER TABLE attractions
            ADD SPATIAL INDEX idx_attractions_location (location);
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.statistics
        WHERE table_schema = DATABASE()
          AND table_name = 'attractions'
          AND index_name = 'ftx_attractions_name'
    ) THEN
        ALTER TABLE attractions
            ADD FULLTEXT INDEX ftx_attractions_name (name, address) WITH PARSER ngram;
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = DATABASE()
          AND table_name = 'hotels'
          AND column_name = 'point'
    ) THEN
        ALTER TABLE hotels
            ADD COLUMN point POINT
                GENERATED ALWAYS AS (POINT(longitude, latitude)) STORED NOT NULL;
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.statistics
        WHERE table_schema = DATABASE()
          AND table_name = 'hotels'
          AND index_name = 'idx_hotels_point'
    ) THEN
        ALTER TABLE hotels
            ADD SPATIAL INDEX idx_hotels_point (point);
    END IF;

    IF NOT EXISTS (
        SELECT 1
        FROM information_schema.statistics
        WHERE table_schema = DATABASE()
          AND table_name = 'hotels'
          AND index_name = 'ftx_hotels_name'
    ) THEN
        ALTER TABLE hotels
            ADD FULLTEXT INDEX ftx_hotels_name (name, location) WITH PARSER ngram;
    END IF;
END$$

DELIMITER ;

CALL ensure_mysql_spatial_indexes();

DROP PROCEDURE ensure_mysql_spatial_indexes;
