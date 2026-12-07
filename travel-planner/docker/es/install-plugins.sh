#!/bin/sh
# Elasticsearch 插件安装（只需执行一次，装完重启容器生效）
#
# 为什么单独一个脚本：官方 elasticsearch:8.15.3 镜像不含中文分词，
# 而 IK / Pinyin 插件不在 Docker Hub 上，只能运行时从镜像站下载安装。
# 装好的插件落在 /usr/share/elasticsearch/plugins，随容器保存；
# 若要持久化，可把该目录挂到 volume（见 docs/SEARCH-ES-CANAL.md 第 2.4 节）。
set -e

ES_CONTAINER="${ES_CONTAINER:-travel-es}"
ES_VERSION="${ES_VERSION:-8.15.3}"
PREFIX="${PLUGIN_MIRROR:-https://get.infini.cloud/elasticsearch}"

echo "==> 目标容器: $ES_CONTAINER (ES $ES_VERSION)"

for plugin in analysis-ik analysis-pinyin; do
  echo "==> 安装 $plugin"
  docker exec "$ES_CONTAINER" bin/elasticsearch-plugin install --batch \
    "$PREFIX/$plugin/$ES_VERSION"
done

echo "==> 已安装插件："
docker exec "$ES_CONTAINER" bin/elasticsearch-plugin list

echo "==> 重启 $ES_CONTAINER 使插件生效"
docker restart "$ES_CONTAINER"
echo "==> 完成。等待 30~60 秒后 ES 才会重新可用。"
