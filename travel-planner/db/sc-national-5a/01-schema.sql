-- 全国 5A 级旅游景区独立库
--
-- 用途：景点检索只读这一张表，不依赖 Elasticsearch。
-- 数据口径：文化和旅游部公布的国家 5A 级旅游景区名单。
-- 执行：mysql -u root -p < 01-schema.sql

CREATE DATABASE IF NOT EXISTS sc_national_5a
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

USE sc_national_5a;

DROP TABLE IF EXISTS scenic_spot;

CREATE TABLE scenic_spot (
  id           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
  name         VARCHAR(120) NOT NULL                COMMENT '景区名（已剥离行政区前缀）',
  full_name    VARCHAR(200) NOT NULL DEFAULT ''     COMMENT '名单原名',
  province     VARCHAR(40)  NOT NULL DEFAULT ''     COMMENT '省级行政区',
  city         VARCHAR(40)  NOT NULL DEFAULT ''     COMMENT '地级市',
  district     VARCHAR(60)  NOT NULL DEFAULT ''     COMMENT '区县',
  level        VARCHAR(8)   NOT NULL DEFAULT '5A'   COMMENT '等级',
  rated_year   SMALLINT     NOT NULL DEFAULT 0      COMMENT '评定年份',
  longitude    DECIMAL(10,7)         DEFAULT NULL   COMMENT '经度',
  latitude     DECIMAL(10,7)         DEFAULT NULL   COMMENT '纬度',
  alias        VARCHAR(200) NOT NULL DEFAULT ''     COMMENT '拼音首字母串，如 xhfjq',
  full_pinyin  VARCHAR(200) NOT NULL DEFAULT ''     COMMENT '名称全拼，如 xihufengjingqu',
  summary      VARCHAR(500) NOT NULL DEFAULT ''     COMMENT '省市区县拼接的展示副标题',
  source       VARCHAR(200) NOT NULL DEFAULT '全国5A级景区库' COMMENT '来源',
  create_time  TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '入库时间',
  PRIMARY KEY (id),
  KEY idx_spot_city (city),
  KEY idx_spot_province (province),
  KEY idx_spot_name (name),
  KEY idx_spot_alias (alias),
  KEY idx_spot_pinyin (full_pinyin),
  FULLTEXT KEY ftx_spot_name (name, full_name, city, province) WITH PARSER ngram
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci
  COMMENT='全国 5A 级旅游景区';
