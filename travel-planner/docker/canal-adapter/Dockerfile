FROM eclipse-temurin:8-jre

ENV CANAL_HOME=/opt/canal-adapter \
    LANG=C.UTF-8 \
    TZ=Asia/Shanghai

WORKDIR /opt

# The official canal.adapter-1.1.8.tar.gz has NO top-level directory:
# bin/conf/lib/logs/plugin land directly in the extraction dir.
COPY canal.adapter-1.1.8.tar.gz* /tmp/
RUN mkdir -p $CANAL_HOME \
 && tar -xzf /tmp/canal.adapter-1.1.8.tar.gz -C $CANAL_HOME \
 && rm -f /tmp/canal.adapter-1.1.8.tar.gz \
 && chmod +x $CANAL_HOME/bin/*.sh \
 && mkdir -p $CANAL_HOME/logs $CANAL_HOME/conf/es7

COPY entrypoint.sh /opt/entrypoint.sh
RUN chmod +x /opt/entrypoint.sh

EXPOSE 8081

ENTRYPOINT ["/opt/entrypoint.sh"]
