FROM python:3.12-slim

# PYTHONUNBUFFERED：日志不被缓冲，docker logs 能实时看到每一步；
# PYTHONDONTWRITEBYTECODE：容器里没有"下次启动"的概念，别留 .pyc
ENV PYTHONUNBUFFERED=1 \
    PYTHONDONTWRITEBYTECODE=1 \
    PIP_NO_CACHE_DIR=1 \
    TZ=Asia/Shanghai

WORKDIR /app

# 依赖单独一层：改代码不必重装依赖，构建缓存才有意义
COPY requirements.txt ./
RUN pip install --no-cache-dir -r requirements.txt

# 只拷运行需要的文件；tests / .venv / 本地 sqlite / outputs 走 .dockerignore
COPY app ./app
COPY server.py main.py adapter.py events.py rework.py ./
COPY data ./data

# 非 root 运行：容器被拿下时，最少别让攻击者直接是 root
RUN useradd --create-home --uid 10001 agent \
    && mkdir -p /app/outputs /app/.cache \
    && chown -R agent:agent /app
USER agent

EXPOSE 8100

# 探活用 python 而不是 curl：slim 镜像里不装 curl，少一个包少一份攻击面
HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
    CMD python -c "import sys,urllib.request; sys.exit(0 if urllib.request.urlopen('http://127.0.0.1:8100/healthz', timeout=3).status == 200 else 1)"

# 绑 0.0.0.0 才能被 compose 里的 backend 访问；本机直跑仍可用 --host 127.0.0.1
CMD ["python", "-m", "uvicorn", "server:app", "--host", "0.0.0.0", "--port", "8100"]
