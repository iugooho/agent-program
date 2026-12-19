# TripStar 前端

Vue 3.5 + Vite 6 + TypeScript 的 TripStar 用户端与运营后台，长期手写维护，不从模板重新生成。后端通过 `/api`、`/ws` 同源代理联调。

## 快速开始

IDEA 中选择共享配置 **`TripStar - 前端 (Vue)`**；联调整体选择 **`TripStar - 启动整套`**。启动后访问 `http://localhost:15174`。

| 命令（在本目录） | 说明 |
| --- | --- |
| `npm ci` | 按 lockfile 安装依赖 |
| `npm run dev` | Vite 开发；读取上一级 `.env.local` 的 `VITE_DEV_PORT`、`VITE_API_TARGET` |
| `npm run typecheck` | `vue-tsc --noEmit` |
| `npm run test` | Vitest 全量单测（jsdom） |
| `npm run build` | 类型检查 + Vite 生产构建 + `geo-slim` 地图抽稀 |
| `npm run preview` | 预览生产产物 |
| `npm run lint:ci` | ESLint 只检查（不改文件） |
| `npm run format:check` | Prettier 只检查 |
| `npm run format`、`npm run lint` | 写入格式修复；会改文件，先确认工作区 |
| `npm run gen:api` | 从 `../docs/openapi.json` 重新生成 `src/api/schema.ts` |

端口：原生 `.env.local` 约定 `VITE_DEV_PORT=15174`、`VITE_API_TARGET=http://127.0.0.1:18080`；没有本地配置时 Vite 回退 `5174` 与 `http://localhost:8080`。Docker 生产镜像由 Nginx 提供前端并从容器网络代理后端。`/ws` 同样走同源代理，不在组件里写后端 host。

## 路由地图

| 路径 | 页面/能力 | 主要入口 |
| --- | --- | --- |
| `/` | 夜航首页、开屏、地图探索「漫游中国」 | `HomeView`、`SplashIntro`、懒加载 `ChinaExplorer` |
| `/planner` | 智能规划：会话、小风对话、Agent 进度、地图/知识、成稿与修订 | `features/planner/views/PlannerView.vue` |
| `/trips` | 我的行程：搜索历史、空/错/加载状态、深色成稿阅读 | `MyTripsView` + `views/trip/TripItineraryDetail` |
| `/profile` | 个人中心：资料、旅行偏好、头像工作室、账号安全、通知/隐私/导出/注销 | `ProfileView`、`components/profile/*` |
| `/dashboard` | 运营数据大屏：实时指标、地图、链路/队列/漏斗 | `DashboardView`、`EChartsPanel` |
| `/admin` | 运营配置：提示词版本、线路库 | `AdminConfigView` |
| `/admin/console` | 企业后台：用户、审核、行程、操作日志、运行日志、定时任务 | `AdminConsoleView` + `features/admin/*Panel` |
| `/admin/support` | 在线客服后台 | `AdminSupportView` |
| `/admin/access`、`/admin/rbac` | 权限验证、角色/权限/数据范围/成员授权 | `AdminAccessView`、`RbacAdminView` |
| `/admin/agent-trace` | 智能体调试、运行回放 | `AgentTraceView` |
| `/knowledge` | 知识图谱查询/编辑 | `KnowledgeView` + `components/knowledge/*` |
| `/portrait`、`/admin/segments` | 用户画像、分群 | `PortraitView`、`UserSegmentsView` |
| `/login`、`/register` | 磨砂玻璃登录/注册 | `LoginView`、`RegisterView` |
| `/chat/:conversationId?` | 旧会话地址，重定向到 `/planner` | router redirect |
| `/search` | 旧图鉴地址，兼容跳回首页地图区 `/?section=map` | router redirect；旧 `SearchView` 与 `api/search.ts` 已下线 |
| `/403` | 无权限玻璃卡 | `ForbiddenView` |

首页地图选中「景点 + 天数 + 偏好」后走 `/planner?prompt=...&autoSend=1`，由现有 Planner 读 query 自动开启新会话；游客通过正常鉴权进入。旧 `/search` 不再渲染检索图鉴，后端检索接口仍供智能体/工具调用，不属于前端当前页面。

## 目录结构

```text
frontend/
├── index.html                 夜航主题色、页面标题与描述
├── package.json / lockfile    依赖与脚本
├── vite.config.ts             读共享 .env.local、@ 别名、/api /ws 代理
├── vitest.config.ts / tsconfig / eslint / prettier
├── public/
│   ├── explorer/              16 张首页景点实景图（1200×800 JPEG，自托管）
│   ├── avatars/               8 张旅行头像预设（512×512 PNG，自托管）
│   ├── geo/                   china.json 与 city-point.json；构建后由 geo-slim 抽稀 dist
│   └── stickers/              客服贴纸等静态资源
├── scripts/gen-api-types.mjs  契约生成前端类型
└── src/
    ├── main.ts                App、Pinia、Router、Telemetry、main.css + night-voyage.css
    ├── App.vue                全站壳：开屏状态、玻璃顶栏、氛围层、路由转场、客服
    ├── api/                   http 实例 + 各域封装；schema.ts 自动生成，勿手改
    ├── assets/                main.css、night-voyage.css、Logo、背景图
    ├── auth/                  权限导航配置与 tokenStorage
    ├── components/            EChartsPanel、SplashIntro、ChinaExplorer、SupportChatWidget
    │   ├── profile/           ProfileEditDialog、AvatarPickerDialog、安全/隐私面板
    │   ├── knowledge/         图谱、表格、编辑对话框
    │   ├── planning/          规划进度等通用组件
    │   ├── evidence/          证据面板
    │   └── common/            Markdown 等
    ├── data/                  chinaExplorer.ts（分区/景点/提示词）、avatarPresets.ts
    ├── features/
    │   ├── planner/           路由页、事件、知识/地图/POI 组件
    │   └── admin/             企业后台六个业务面板
    ├── realtime/              SSE 解析、STOMP、统计实时帧、客服实时
    ├── router/                路由与权限守卫
    ├── stores/                auth/chat/planning/portrait Pinia
    ├── telemetry/             前端埋点与客户端错误上报
    ├── utils/                 收藏、Markdown、splashState 等
    ├── views/                 页面与 trip 子视图
    └── __tests__/             Vitest 测试
```

Dependencies：`vue`、`vue-router`、`pinia`、`axios`、`echarts`、`@stomp/stompjs`、`html2canvas`；工具链 Vite、TypeScript、vue-tsc、ESLint、Prettier、Vitest、jsdom。不要为一次效果随意加库，先用 CSS/ECharts 与已有组件解决。

## 夜航视觉系统

详细 token、页面覆盖和检查单在 [../docs/界面与动效规范.md](../docs/界面与动效规范.md)。

- 全站主题由 `src/assets/night-voyage.css` 统一覆盖，`App.vue` 根 `ts-nocturne` 始终启用。页面自己的 scoped 布局仍保留，但颜色、面板、输入、按钮、状态与浮层统一夜航语言。
- 色彩：背景 `#031218/#04151b`、象牙 `#f8f1e3`、暖金 `#ffda9d/#e6a15c`、青绿 `#79e4d5`、珊瑚错误 `#ff9c9c`、灯板玻璃深青透明叠层。主行动暖金底深字，次行动青绿描边玻璃，危险操作酒红/珊瑚。
- 字体：大标题宋体回退；正文 Aptos/Segoe UI/PingFang/Microsoft YaHei；英文小眉题宽字距仅做层级，不铺长段。
- 页面根不得再留整片白底/白表格/白弹窗/白装饰圆；改到子组件、Teleport 浮层、placeholder、空/错/加载、selected/disabled 都要在浏览器核对。
- 产品助手是 **小风**。界面文案不出现开发者角色或“恋恋”等口吻；参考 `../docs/persona-xiaofeng.md`。

### 开屏 `SplashIntro.vue`

约 2.3s 罗盘星轨进度，点击/Enter/Space/Esc 可加速；点击首页品牌可重播。进度用直接 DOM `scale3d` + 节流数字更新，退出只透明/位移；`prefers-reduced-motion` 静态快速收起并恢复滚动锁。

### 漫游中国 `ChinaExplorer.vue`

异步分包。ECharts 地图来自 `/geo/china.json`，数据在 `data/chinaExplorer.ts`。交互：8 分区标签、点亮省份点击、地区景点卡；右侧资料卡包含实景图/亮点/最佳时节/停留/主题；底部选时长与偏好后调用 `buildExplorerPlanPrompt` 进入规划。未收录省份只给提示；不改回旧检索图鉴。

景点照片为本地 1200×800 JPEG，位于 `public/explorer/`，来源记录在 `../docs/图片来源.md`。新增景点同时更新数据、素材、来源与测试，非首屏图用 `loading="lazy" decoding="async"` 和明确宽高。

### 头像工作室 `AvatarPickerDialog.vue`

个人中心点击头像或“更换头像”打开。8 个本地夜航头像；上传 JPG/PNG≤2MB、32～4096 尺寸，圆形取景拖动、滚轮/滑块缩放、重置/换图。输出 512 JPEG 后仍调用现有 `uploadAvatar`，由后端二次校验保存 512 PNG。头像预设数据与 `validateAvatarFile` 在 `src/data/avatarPresets.ts`，测试在 `AvatarPickerDialog.spec.ts`。

## 动效与帧率约束

- 优先仅 `transform`/`opacity`；大面板 `backdrop-filter` 保持约 10–18px，移动端关键大容器关闭滤镜回退实色玻璃。不要新增持续的全屏模糊/噪点/扫描/呼吸大层，不要 `background-attachment: fixed` 大图。
- 滚动使用 `{passive:true}` + rAF 合并；进度条直接写 DOM transform；指针光斑在独立图层移动，不重绘父级渐变；未激活页面/减少动效不跑循环。
- 首页、开屏等关键体验的实测基线与 Headless 限制见规范文档。改全局动效或玻璃前先留基线，改后对比 RAF 帧间隔、Long Tasks、Task/Style/Layout 时间。
- 所有动效降级尊重 `prefers-reduced-motion`；图标按钮有 aria-label，状态可读，键盘可达；地图标签与景点卡提供可键盘路径。

## 接口、状态与开发约定

- 只通过 `src/api/<域>.ts` 与 `src/api/http.ts` 调用后端，不直接 `axios`、不硬编码主机；`import type { ApiResponseXxx } from '@/api/schema'`。
- `src/api/schema.ts` 由 `npm run gen:api` 从 `../docs/openapi.json` 生成，绝不手改；后端改 DTO/Controller 后先刷新契约再生成，同提交。
- 跨页面认证/会话/规划等进 Pinia；实时进度复用 `realtime/sse.ts`，STOMP 用 `realtime/stompClient.ts`。带 Authorization 的 SSE 用 fetch stream，不用原生 EventSource。
- `utils/splash.ts` 的响应式开屏状态可重播；`App.vue` 路由切换用轻量 Transition，不对整页做动态模糊。
- 统一 UTF-8、LF、2 空格；`@/` 别名。提交前跑四项门禁；ECharts 注册按需引入，不在每页整包 import。

## 测试与质量基线

```powershell
npm run lint:ci
npm run format:check
npm run test
npm run build
```

2026-12-18：**28 test files / 104 tests passed**。覆盖开屏自动关闭/点击加速/重播/滚动解锁、地图数据完整与 AI 上下文、头像预设校验/选择保存/已有头像默认状态、规划器与后台组件、认证/导航/SSE/埋点等。ESLint 当前 0 errors（保留 `MarkdownText` v-html 与 `KnowledgeView` 属性顺序两条既有 warning）；typecheck、Prettier、build 全通过。

`npm run build` 会通过 `scripts/geo-slim.mjs` 抽稀 `dist/geo`；不要将抽稀产物回写 `public/geo`。新增页面/模块顺序：`api` 封装 → `views` 懒加载页 → router 权限 → 复用组件 → 必要时 Pinia → tests，并同步 README/规范与素材来源。
