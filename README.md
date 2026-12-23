# CareerPilot

简历驱动的个人画像与职业方向探索系统。

CareerPilot 面向计算机类在校生与应届生，从用户导入或制作的简历出发，通过证据整理、必要澄清和用户确认形成能力画像，再提供可解释的职业方向探索建议，由用户主动选择感兴趣的方向。

> 当前状态：前端为 Vue 3 + TypeScript + Vite（含工作台重设计与三风格 A4 简历实时预览）；API 网关（`gateway/`）负责入口校验、限流与 HMAC 签名；业务后端（`backend/`）为 Java 21 + Spring Boot，已规范拆分为 Controller / Service / Repository 三层，默认接入真实 PostgreSQL 业务库；Python AI 模型端（`ai-service/`）基于 FastAPI + Pydantic v2 实现受控工作流与 OpenAI 兼容模型适配器。尚未实现扫描件 OCR 与小程序端。

## 启动项目

### 架构与端口一览

| 服务 | 目录 | 默认地址 | 健康检查 |
|---|---|---|---|
| Vue 3 前端 | `frontend/` | http://127.0.0.1:5173/ | — |
| API 网关层 | `gateway/` | http://127.0.0.1:8088 | http://127.0.0.1:8088/gateway/health |
| Java 业务后端 | `backend/` | http://127.0.0.1:8080 | http://127.0.0.1:8080/api/v1/health |
| Python AI 模型端 | `ai-service/` | http://127.0.0.1:8090 | http://127.0.0.1:8090/health |
| PostgreSQL 业务库 | 本机服务 | `127.0.0.1:5432`（库名 `careerpilot`） | `pg_isready -h 127.0.0.1 -p 5432` |

请求链路：`浏览器（5173） → Vite /api 代理 → API 网关（8088） → Java 业务后端（8080） → PostgreSQL（5432） / Python AI 模型端（8090）`。

---

### 方式一：完整全栈启动（macOS / Linux，推荐）

#### 前置环境
- **JDK 21** 与 **Maven 3.9+**
- **PostgreSQL 16+**（已创建用户 `careerpilot` / 密码 `careerpilot` / 数据库 `careerpilot`）
- **Python 3.11+** 与 **`uv`**
- **Node.js 22.12+**

#### 1. 准备 PostgreSQL 业务库

确保 PostgreSQL 正在运行，首次使用时创建账号与数据库并初始化表结构：

```bash
psql -U postgres -c "CREATE USER careerpilot WITH PASSWORD 'careerpilot';"
psql -U postgres -c "CREATE DATABASE careerpilot OWNER careerpilot;"
PGPASSWORD=careerpilot psql -h 127.0.0.1 -p 5432 -U careerpilot -d careerpilot \
  -f backend/src/main/resources/schema-postgresql.sql
```

> 后端启动时也会通过 `application-postgresql.properties` 自动以幂等方式检查并创建缺失表。

#### 2. 启动 Python AI 模型端（终端 1 · 端口 8090）

```bash
cd ai-service
uv sync --dev
INTERNAL_AI_TOKEN=careerpilot-internal-dev-token \
  uv run uvicorn app.main:app --host 127.0.0.1 --port 8090
```

#### 3. 启动 Java 业务后端（终端 2 · 端口 8080）

```bash
cd backend
SPRING_PROFILES_ACTIVE=postgresql \
DATABASE_URL=jdbc:postgresql://127.0.0.1:5432/careerpilot \
DATABASE_USER=careerpilot \
DATABASE_PASSWORD=careerpilot \
AI_SERVICE_URL=http://127.0.0.1:8090 \
INTERNAL_AI_TOKEN=careerpilot-internal-dev-token \
GATEWAY_SHARED_SECRET=careerpilot-gateway-dev-secret \
GATEWAY_REQUIRE_SIGNATURE=true \
  mvn spring-boot:run
```

> 如需在页面中保存用户自定义外部模型 API 密钥，可一并传入 `MODEL_ENCRYPTION_KEY`（Base64 编码的 32 字节随机密钥）与 `MODEL_ALLOWED_HOSTS`（如 `api.openai.com,api.deepseek.com`）。不要将真实密钥提交至 Git。完整环境变量模板见 [backend/.env.example](backend/.env.example)。

#### 4. 启动 API 网关层（终端 3 · 端口 8088）

```bash
cd gateway
BACKEND_UPSTREAM_URL=http://127.0.0.1:8080 \
GATEWAY_SHARED_SECRET=careerpilot-gateway-dev-secret \
  mvn spring-boot:run
```

> `GATEWAY_SHARED_SECRET` 需与业务后端保持一致；网关会校验路径白名单、拦截 `/internal/**`、限制请求体体积、按 IP 限流，并为转发请求注入 `HMAC-SHA256` 签名。

#### 5. 启动 Vue 3 前端（终端 4 · 端口 5173）

```bash
cd frontend
npm ci --include=dev
VITE_DATA_MODE=api npm run dev
```

打开浏览器访问 http://127.0.0.1:5173/ ：
- 首次进入请点击“创建账号”注册，没有默认账号；密码至少 10 位字符。
- `frontend/vite.config.ts` 默认将 `/api` 代理至网关 `http://127.0.0.1:8088`（如需更改网关端口，可设置 `CAREERPILOT_API_PROXY_TARGET`）。

---

### 方式二：仅预览前端界面（演示模式，无需启动后端与数据库）

只看界面交互、简历编辑与三套 A4 预览模板时，直接在 `frontend/` 启动内存演示模式：

```bash
cd frontend
npm ci --include=dev
npm run dev
```

访问 http://127.0.0.1:5173/ 。演示模式不上传文件、不调用模型、刷新即清除数据。

---

### 方式三：Windows 一键启动脚本（基础前后端）

Windows 10／11 下仍可使用根目录脚本快速拉起本地基础前后端（默认使用本地文件 H2，如需完整网关、PostgreSQL 与 Python AI 服务请参考上方全栈步骤）：

```powershell
.\start.cmd
# 或仅检查环境：
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/start.ps1 -Check
```

---

### 运行全栈自动化测试

```bash
# 1. Java 业务后端（含架构分层测试 ArchitectureLayerTest 与真实 PostgreSQL 集成测试）
mvn -f backend/pom.xml test

# 2. API 网关层（路径拦截、限流、HMAC 签名测试）
mvn -f gateway/pom.xml test

# 3. Python AI 模型端（工作流、输出校验与内部认证测试）
cd ai-service && uv run pytest -v

# 4. Vue 3 前端（单元测试 + TypeScript 类型检查 + 生产构建）
cd frontend && npm test && npm run build
```

### 导入文本型 PDF

登录后进入“导入简历”，上传不超过 2MB、1–10 页的未加密文本型 PDF。系统提取原文并生成保守规则草稿，核对、补齐字段后点击“确认并保存”。不需要配置模型，也不会把文件发送给外部模型。

扫描件不支持 OCR；双栏阅读顺序、无标签项目和其他自由排版不保证自动识别，未识别信息保留在原文中。原文件只暂存于私有数据库字段，解析完成后清除；未确认草稿保留 24 小时，确认后仅在简历版本中保存必要原文来源。完整范围及限制见 [PDF 导入说明](backend/pdf-import.md)。

## 查看设计

用浏览器打开 [网页原型](design/index.html)，无需业务服务。当前界面按“最小必要”原则保留简历导入／制作、画像与证据、方向选择、任务及隐私状态，移除了宣传、装饰、帮助、品牌展示与评审控件。所有数据为合成演示，不上传文件、不调用模型、不持久化输入。

设计说明见[设计交付索引](design/README.md)、[产品设计规范](docs/product-design.md)和[小程序适配方案](docs/miniprogram-design.md)。design/ 是框架无关的历史原型；frontend/ 是唯一业务前端，使用 Vue 3 实现，小程序尚未开发。

## 首版要解决的问题

- 有简历：导入材料，核对抽取结果，保存结构化简历版本。
- 无简历：使用固定结构填写、编辑、预览和保存简历。
- 不知道如何定位自己：查看有证据来源、可纠正的能力画像。
- 不知道可以探索哪些方向：了解候选方向、支持依据、证据缺口与未知条件。
- 保留决定权：确认或修正画像，拒绝推荐、选择多个方向或暂不选择。

主流程：

```text
导入已有简历 ── 提取与核对 ──┐
                            ├─ 保存简历版本 ── 发起分析
制作结构化简历 ── 编辑与预览 ┘                   │
                                     必要时澄清与补充
                                               │
                                     画像草稿与用户确认
                                               │
                                     职业方向建议与用户选择
```

上传成功不等于解析成功，模型输出不等于用户确认。职业探索建议不是录用保证，也不是职业定论。

## MVP 范围

必须包含简历导入与核对、手工制作、统一数据结构与版本、画像证据溯源、澄清与确认、方向目录与推荐、方向选择、持久化分析任务、失败反馈与重新分析、用户隔离和隐私保护。

首版不包含岗位搜索或采集、每日寻岗推送、学习路线与教练、自动投递、模拟面试、就业概率预测、大量简历模板、复杂多 Agent 团队或微服务集群。不建设这些模块的空页面或不可用按钮。

## 设计原则

- 结论可追溯：展示依据、来源类型、是否为推断及用户确认状态。
- 未知如实保留：“简历未提及”不等于“不会”，“学过”不等于“熟练实践”。
- 尊重明确偏好：不推测未表达的兴趣、城市偏好或求职意愿。
- 不制造精确错觉：不输出无依据的能力分、录用概率或适配百分比。
- 业务状态可靠：任务、版本和结果持久化，处理重复请求、重复回调和服务重启。
- 默认保护隐私：按用户鉴权，模型输入最小化，普通日志不包含简历原文。

Agent 能力重点是受约束的工具调用、信息不足时进入澄清分支、用户确认后恢复、输出校验与明确失败路径，不宣称复杂自主规划能力。

## 技术方向

当前全栈各模块职责与实现方案如下：

| 部分 | 职责与实现方案 |
|---|---|
| 前端 (`frontend/`) | Vue 3 + TypeScript + Vite；工作台视图、三风格 A4 简历预览与打印导出、演示／API 适配边界 |
| API 网关 (`gateway/`) | Java 21 + Spring Boot；路径白名单、`/internal/**` 隔离、体积/头校验、IP 限流、HMAC-SHA256 签名透传 |
| Java 业务后端 (`backend/`) | Java 21 + Spring Boot + JDBC；严格划分为 Controller / Service / Repository 三层，实现用户、PDF 导入、简历版本、模型配置及分析状态机 |
| Python AI 服务 (`ai-service/`) | Python 3.11+ + FastAPI + Pydantic v2 + httpx；受控工具回调、澄清与画像/方向工作流、OpenAI 兼容适配器与规则兜底 |
| 数据库 | 真实业务库默认接入 **PostgreSQL 16+**（`schema-postgresql.sql`）；单元测试支持内存 H2 |
| 文件存储 | 首版 PDF 暂存在私有数据库二进制字段（PostgreSQL `BYTEA`），解析后清除 |
| 任务调度 | 持久化数据库任务表 + 租约领取与超时恢复（`AnalysisTaskWorker` / `ResumeImportWorker`） |

首版是否直接接入 RocketMQ、Redis 尚未确定。详细建议见[架构设计](docs/architecture.md)和[待确认事项](docs/decisions.md)。

## 文档导航

[MVP 需求与验收清单](docs/MVP需求与验收清单.md)是需求基线；新增文档均为基于它整理的开发草案。冲突时先依据需求基线澄清，不由技术文档静默改变产品范围。

| 文档 | 用途 |
|---|---|
| [20261222 架构与体验升级需求文档](docs/20261222需求文档.md) | 后端三层规范、API 网关校验、PostgreSQL 接入、Python AI 服务与前端视觉重设计需求 |
| [开发文档索引](docs/README.md) | 阅读顺序、文档状态和维护规则 |
| [架构设计](docs/architecture.md) | 服务边界、页面职责、任务可靠性与建议工程结构 |
| [数据契约](docs/data-contracts.md) | 简历、证据、画像、推荐、实体与任务状态机 |
| [接口设计](docs/api-design.md) | 用户接口、内部 AI 接口、幂等和错误规范 |
| [AI 工作流](docs/ai-workflow.md) | 澄清、人工确认、工具权限、校验与恢复 |
| [开发计划](docs/development-plan.md) | A～E 阶段、垂直切片、完成标准与开发提示模板 |
| [测试与验收](docs/testing-acceptance.md) | 正常与异常案例、需求映射、评测和演示 |
| [安全与隐私](docs/security-privacy.md) | 权限、文件安全、脱敏、删除与数据生命周期 |
| [本地开发与运维](docs/local-development.md) | 工程初始化前检查、配置、日志与恢复准备 |
| [待确认事项与决策](docs/decisions.md) | 选型、预算、范围和决策记录 |
| [产品设计规范](docs/product-design.md) | 品牌、视觉变量、页面布局、模块状态和交互规范 |
| [小程序适配方案](docs/miniprogram-design.md) | 导航、表单、文件、证据、安全区及跨端体验 |
| [前端工程说明](frontend/README.md) | 启动、数据模式、组件、构建、测试和真实 API 待接项 |

## 开发路线

1. 阶段 A：冻结数据契约和状态转换，用合成样例验证结构。
2. 阶段 B：实现不依赖 AI 的基础业务，跑通两种简历入口与用户隔离。
3. 阶段 C：接入持久化任务和 AI，完成证据画像、澄清、纠正与确认。
4. 阶段 D：维护有来源和版本的方向目录，完成解释与用户选择。
5. 阶段 E：验证幂等、超时、重启、版本一致性、隐私和端到端演示。

目前所有阶段均未验收，不根据代码生成速度承诺工期。

## 如何开始

按上方一键启动命令运行前后端，具体能力与限制见[后端说明](backend/README.md)，前端构建与测试见[前端说明](frontend/README.md)。后续业务开发按[开发计划](docs/development-plan.md)继续完善数据契约、任务、模型及存储；不将基础业务切片或内存演示当成已完成产品。

## 参考与许可

简历编辑体验参考 [Magic Resume](https://github.com/JOYCEQL/magic-resume)，不代表已复用其代码，也未确认其现成导入能力。需求基线记录其 README 声明 Apache 2.0 加附加非商业使用限制；直接复用前必须核对许可证正文、素材和依赖，不能按无附加限制的标准 Apache 2.0 处理。

本仓库尚未选定开源许可证；本文不授予第三方代码使用许可。
