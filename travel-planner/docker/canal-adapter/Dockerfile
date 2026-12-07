FROM eclipse-temurin:8-jre

ENV CANAL_HOME=/opt/canal-adapter \
    LANG=C.UTF-8 \
    TZ=Asia/Shanghai

WORKDIR /opt

# canal.adapter-1.1.8.tar.gz 中间件底座：bin/conf/lib/plugin/logs 直接在根下（官方包没有顶层目录）。
# 不用 ADD tar.gz 自动解压、也不在构建时解压，因为那份 140MB 的 tar.gz 在多次搬运中会缺尾
# （tar: Unexpected EOF in archive）。改用 build context 里的 canal-adapter-root 目录，
# 由 scripts/export-canal-adapter-base.ps1 从镜像里导出一次即可。
COPY canal-adapter-root/ /opt/canal-adapter/
RUN chmod +x $CANAL_HOME/bin/*.sh \
 && mkdir -p $CANAL_HOME/logs $CANAL_HOME/conf/es7

COPY application.yml $CANAL_HOME/conf/
COPY logback.xml $CANAL_HOME/conf/
COPY es7/ $CANAL_HOME/conf/es7/

COPY entrypoint.sh /opt/entrypoint.sh
RUN chmod +x /opt/entrypoint.sh

EXPOSE 8081

ENTRYPOINT ["/opt/entrypoint.sh"]
