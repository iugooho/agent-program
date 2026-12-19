# docs

本目录保留当前有效的接口契约、错误码、请求保护规则、小风人设、界面规范、课程对照与素材来源。历史成员交付、实验报告与旧版操作手册已清理。

## 接口契约

`openapi.json` 是自动生成的接口契约，也是前后端类型的唯一可信源：

```text
backend DTO / Controller -> docs/openapi.json -> frontend/src/api/schema.ts
            真源                 契约（提交）             生成类型（勿手改）
```

- 后端真源是 DTO 与 Controller，springdoc 输出 `/v3/api-docs`；`OpenApiContractTest` 校验已提交契约。
- 前端 `frontend/scripts/gen-api-types.mjs` 只依赖 Node 内置模块，由契约生成 TypeScript 类型。
- 不手改 `openapi.json` 和 `schema.ts`。

### 改接口的流程

在 `travel-planner` 目录执行：

```powershell
# 1. 改后端 DTO / Controller 后刷新契约
./backend/mvnw.cmd -B -f backend/pom.xml test -Dopenapi.write=true

# 2. 刷新前端类型
npm --prefix frontend run gen:api

# 3. 分别运行后端、前端与智能体测试（命令见上一级 README）
```

第 3 步通过后，把「后端代码 + `docs/openapi.json` + `frontend/src/api/schema.ts`」放进同一个提交。

## 其他文档

- [error-codes.md](error-codes.md)：统一响应形状、错误码表与异常使用方式。
- [request-protection.md](request-protection.md)：请求 ID、幂等、防重放与 Actuator 暴露规则。
- [persona-xiaofeng.md](persona-xiaofeng.md)：对话助手「小风」的人设与表达边界。
- [界面与动效规范.md](界面与动效规范.md)：夜航视觉 token、全站页面覆盖、开屏/地图/头像工作室、性能基线与新页面检查单。
- [logging/log-manage.md](logging/log-manage.md)：后台日志管理六类视图、四张来源表、查询口径与旧链接兼容。
- [课程要求对照.md](课程要求对照.md)：13 项课程要求的实现位置、测试与证据。
- [答辩评分对照.md](答辩评分对照.md)：按 2024 级期末答辩评分表逐项核对整体设计、部署与技术答辩 13 组指标；区分已实现、部分实现与未实现风险及演示主线。
- [图片来源.md](图片来源.md)：首页探索地图 16 张自托管景点图的来源与使用说明。

项目级协作与移植约束统一在仓库根 `AGENTS.md`；各应用 README 只说明各自目录的运行、结构与验证命令。
