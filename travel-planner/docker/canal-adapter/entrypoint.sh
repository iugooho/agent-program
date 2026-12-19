#!/bin/sh
# canal-adapter resolves mapping configs two different ways:
#
#  1) MappingConfigsLoader.loadConfigs(es.version) reads the plain relative path
#     "../conf/<es.version>" against the JVM working directory (/opt/canal-adapter).
#  2) Util.getConfDirPath(es.version) walks "../conf/<es.version>" (then
#     "<es.version>") from the classpath root, which is /opt/canal-adapter/conf
#     because conf is the first entry of -classpath.
#
# (1) needs /opt/conf/es7, (2) needs /opt/canal-adapter/conf/../conf/es7 which is
# exactly the same /opt/conf/es7. Mirroring the mounted conf to /opt/conf makes
# both lookups land on real files.
set -e

mkdir -p /opt/conf
rm -rf /opt/conf/es6 /opt/conf/es7 /opt/conf/es8
for d in es6 es7 es8; do
  src="/opt/canal-adapter/conf/$d"
  if [ -d "$src" ]; then
    cp -a "$src" "/opt/conf/$d"
  fi
done

cd /opt/canal-adapter

exec java \
  -Xms512m -Xmx1g \
  -Djava.awt.headless=true \
  -Djava.net.preferIPv4Stack=true \
  -Dfile.encoding=UTF-8 \
  -DappName=canal-adapter \
  -classpath "/opt/canal-adapter/conf:/opt/canal-adapter/lib/*" \
  com.alibaba.otter.canal.adapter.launcher.CanalAdapterApplication
