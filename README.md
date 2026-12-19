# TripStar 旅游规划智能体系统

这是一个 Java 后端 + Vue 前端 + Python 智能体的旅游规划项目。

**新电脑只需要按下面 1～6 步配置一次，然后在 IDEA 里点 Run 就能启动。**

## 1. 先安装这些软件

- [IntelliJ IDEA Ultimate](https://www.jetbrains.com/idea/download/)（建议较新的版本），并在 Plugins 里装好 **Python**、**Node.js** 插件（已自带可跳过）。
- **JDK 21**
- **Node.js 22 或更新版本**（带 npm）
- **Python 3.11 或更新版本**
- **MySQL 8.0**，记住 root 密码
- Git（拉取代码用）

Docker Desktop 只有想一键跑 RabbitMQ、Redis、Kafka、Flink 时才需要；**用 IDEA 启动项目本身只需要 MySQL**。

## 2. 安装项目依赖

以下命令在 **Windows PowerShell** 中执行。打开终端，先进入仓库根目录（里面能看到 `travel-planner` 文件夹和 `README.md`）：

```powershell
# 前端依赖
cd travel-planner/frontend
npm ci
cd ../..

# Python 智能体独立环境（不要用电脑的全局 Python）
cd travel-planner
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install --upgrade pip
.\.venv\Scripts\python.exe -m pip install -r agent_core\requirements-dev.txt
cd ..
```

macOS / Linux 只需要把 `.venv\Scripts\` 换成 `.venv/bin/`，`python` 换成 `python3`。

## 3. 准备 MySQL 数据库

确保 MySQL 8 服务已经启动。用 root 登录后执行：

```sql
CREATE DATABASE IF NOT EXISTS travel CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS tripstar_agent CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE DATABASE IF NOT EXISTS sc_national_5a CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
```

`travel`、`tripstar_agent` 的表和后端数据由项目启动时自动创建，**不要手动建表**。

`sc_national_5a` 是全国 5A 景区检索数据，首次需要导入一次。用 MySQL Workbench 在 `sc_national_5a` 库里依次执行下面两个文件最省事：

```text
travel-planner/db/sc-national-5a/01-schema.sql
travel-planner/db/sc-national-5a/02-data.sql
```

也可以在该目录用命令行执行：

```powershell
cd travel-planner
cmd /c "mysql -uroot -p --default-character-set=utf8mb4 sc_national_5a < db\sc-national-5a\01-schema.sql"
cmd /c "mysql -uroot -p --default-character-set=utf8mb4 sc_national_5a < db\sc-national-5a\02-data.sql"
cd ..
```

上面的 `cmd /c` 写法可在 PowerShell 直接粘贴；`mysql` 需要已加入 PATH，未加入时用 MySQL Workbench 执行即可。

## 4. 创建自己的本地配置

复制模板：

```powershell
cd travel-planner
Copy-Item .env.local.example .env.local
notepad .env.local
```

只需要改这几项：

```dotenv
# 你的 MySQL 用户名和密码
DB_USERNAME=root
DB_PASSWORD=你的MySQL密码

# 随便填几段很长的随机字符，不要照抄示例文字
APP_JWT_SECRET=至少32字节的随机长字符串
APP_AGENT_INTERNAL_TOKEN=随机长令牌
APP_DEV_USER_PASSWORD=本地演示用户密码
APP_DEV_ADMIN_PASSWORD=本地管理员密码
```

其余端口和数据库地址模板已经配好，不用改。`.env.local` 只留在自己电脑上，不要发给别人或上传 Git。

**想用真正的 AI**：再填 `DEEPSEEK_API_KEY`、`DEEPSEEK_MODEL=deepseek-chat`、`SPRING_AI_MODEL_CHAT=deepseek`；要查实时景点/路线还要填高德 **Web 服务** Key `AMAP_API_KEY`。动态地图使用 `AMAP_JS_KEY`，如果高德后台为该 Key 启用了安全密钥，再配套填写 `AMAP_SECURITY_CODE`。不填也能打开系统，但 AI 使用规则降级、无法完成真实模型规划。

## 5. 用 IDEA 打开项目

1. 启动 IDEA，选择 **Open**，打开 **仓库根目录**（有 `AGENTS.md`、`README.md`、`travel-planner` 的那个文件夹）。
2. 如果询问是否信任项目，选 **Trust Project**。等右下角 Maven 导入结束；如果没自动识别，在 `travel-planner/backend/pom.xml` 上右键 **Add as Maven Project**。
3. 设置 JDK：**File → Project Structure → Project → SDK = JDK 21**。
4. 注册 Python 环境：**File → Settings → Languages & Frameworks → Python Interpreter → Add Interpreter → Add Local Interpreter → Select existing**，选择 `travel-planner\.venv\Scripts\python.exe`；把这个解释器的名字设为 **`TripStar Agent`**（必须完全一致），保存。
5. 回到主窗口，右上角运行配置选择 **`TripStar - 启动整套`**，点绿色 **Run ▶**。

这个配置会自动同时启动：

| 服务 | 地址 | 说明 |
| --- | --- | --- |
| 网站 | **http://localhost:15174** | 浏览器打开这个 |
| Java 后端 | http://localhost:18080/api/v1/health | 返回 `status: UP` |
| Python 智能体 | http://127.0.0.1:18100/healthz | 返回 `status: ok` |

启动后，Java 控制台会打印本机的**登录网址、演示用户和管理员账号密码**（从你刚填的 `.env.local` 读取）。用浏览器打开 `http://localhost:15174` 登录即可。

停止项目：点 IDEA 顶部红色方块。如果只停掉了其中一个标签，按 `Ctrl+F2` 选 **「全部停止」**，再 Run 就能重新全部启动。

## 6. 确认启动正常

- 打开 http://localhost:15174 ，能看见夜航开屏和首页说明配置成功。
- 后端健康页显示 `status: UP`，智能体健康页显示 `status: ok`；若智能体失败，看 IDEA 的 `TripStar - 智能体 (Python)` 标签。
- 首次打开页面会自动下载本机静态资源；地图、景点图片和头像预设都在项目里，不依赖外网图床。

## 常见问题

| 现象 | 直接处理 |
| --- | --- |
| 找不到 `TripStar` 运行配置 | 确认打开的是仓库根目录；安装 IDEA 的 Python、Node.js 插件后重新打开项目 |
| Python 配置变灰 / 启动报 SDK 错误 | 现有 Python 解释器必须选项目 `.venv`，且名称必须叫 `TripStar Agent` |
| 后端启动报数据库连接失败 | MySQL 服务没启动、`.env.local` 不叫这个名或放错目录、`DB_PASSWORD` 不对；配置文件必须放在 `travel-planner` 下 |
| 后端启动报缺表 | 确认 `travel`、`tripstar_agent` 已创建；启动后端/智能体后会自动建表，再检查是否有建库权限 |
| 页面能开但 AI 不回答 | `.env.local` 里 DeepSeek 与高德 Key 没填；补齐后必须全部停止再 Run |
| 端口被占用 | 修改 `.env.local` 里的端口；智能体端口同时要改 `.run/TripStar - 智能体.run.xml` 的 `--port` |

## 不想配置环境？用 Docker 整套启动

安装了 Docker Desktop 的电脑可以在仓库根目录执行：

```powershell
docker compose -f travel-planner/docker-compose.yml up -d --build
```

等容器健康后打开 **http://localhost:5174**。Docker 的 MySQL 在 `3307`，Redis、RabbitMQ、Kafka、Flink 都会自动接好；第一次拉取镜像和构建会比 IDEA 启动慢。详细说明见 [travel-planner/README.md](travel-planner/README.md)。

## 更多文档

- [AGENTS.md](AGENTS.md)：所有贡献者必须遵守的工程约束。
- [travel-planner/README.md](travel-planner/README.md)：数据库、Docker、测试与换电脑的完整说明。
- [frontend/README.md](travel-planner/frontend/README.md)：前端页面、夜航设计、动效性能与开发规范。
- [agent_core/README.md](travel-planner/agent_core/README.md)：多智能体、工具降级、成稿回调与智能体测试。
- [界面与动效规范.md](travel-planner/docs/界面与动效规范.md)：开屏、漫游中国地图、头像选择、颜色与帧率基线。
- [日志管理说明](travel-planner/docs/logging/log-manage.md)：后台概览、操作、登录、运行、错误与安全审计六类视图。
- [课程要求对照.md](travel-planner/docs/课程要求对照.md)：课程 13 项要求与对应代码/测试。
- [答辩评分对照.md](travel-planner/docs/答辩评分对照.md)：按期末答辩 100 分评分表逐项对照，含必须如实说明的缺口与演示主线。
- [docs/README.md](travel-planner/docs/README.md)：接口契约、错误码、小风人设、素材来源等全部文档索引。
