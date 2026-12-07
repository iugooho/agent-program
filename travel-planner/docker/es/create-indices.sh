#!/bin/sh
# 首次启动后建索引：travel_attractions / travel_hotels
# ik + pinyin 插件装不上时，自动降级到 standard 分词器版本。
set -e

ES="${ES_URL:-http://elasticsearch:9200}"

echo "==> 等待 ES 就绪: $ES"
i=0
until curl -fsS "$ES/_cluster/health" >/dev/null 2>&1; do
  i=$((i+1))
  [ "$i" -gt 60 ] && echo "ES 未就绪，放弃" && exit 1
  sleep 2
done

echo "==> 检查中文分词插件"
HAS_IK=$(curl -fsS "$ES/_cat/plugins?h=component" 2>/dev/null | grep -c "analysis-ik" || true)
HAS_PY=$(curl -fsS "$ES/_cat/plugins?h=component" 2>/dev/null | grep -c "analysis-pinyin" || true)
if [ "$HAS_IK" = "0" ] || [ "$HAS_PY" = "0" ]; then
  echo "!! analysis-ik=$HAS_IK / analysis-pinyin=$HAS_PY，使用 standard 分词器降级版 mapping"
  echo "!! 降级后 name.pinyin 与 name.initials 不可用，联想只剩中文前缀"
  IK_NAME="standard"
  PY_FILTER='"lowercase"'
else
  echo "OK analysis-ik 与 analysis-pinyin 均已安装"
  IK_NAME="ik_max_word"
  PY_FILTER='"lowercase", "pinyin_filter"'
fi

create_index() {
  IDX="$1"
  FILE="$2"
  if curl -fsS -o /dev/null "$ES/$IDX" 2>/dev/null; then
    echo "==> $IDX 已存在，跳过"
    return 0
  fi
  echo "==> 创建索引 $IDX"
  curl -fsS -X PUT "$ES/$IDX" \
    -H 'Content-Type: application/json' \
    --data-binary "@$FILE"
  echo
}

# 插件齐全用完整 mapping；不齐则用精简版
if [ "$IK_NAME" = "standard" ]; then
  echo "==> 生成降级 mapping"
  for src in attractions hotels; do
    sed -e 's/"ik_max_word"/"standard"/g' \
        -e 's/"ik_smart"/"standard"/g' \
        -e 's/"pinyin_analyzer"/"standard"/g' \
        -e 's/"initials_index_analyzer"/"standard"/g' \
        -e 's/"initials_search_analyzer"/"standard"/g' \
        -e 's/"lowercase", "pinyin_filter"/"lowercase"/g' \
        -e 's/"initials_filter", //g' \
        -e 's/"pinyin_filter"/"lowercase"/g' \
        "/init/$src-index.json" > "/tmp/$src.json"
    # 清理降级后变成空定义的 filter 块
    sed -i 's/"filter": {[^}]*},//g' "/tmp/$src.json" || true
  done
  create_index travel_attractions /tmp/attractions.json
  create_index travel_hotels /tmp/hotels.json
else
  create_index travel_attractions /init/attractions-index.json
  create_index travel_hotels /init/hotels-index.json
fi

echo "==> 索引状态"
curl -fsS "$ES/_cat/indices?v"
echo "==> 完成"
