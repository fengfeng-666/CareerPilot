# CareerPilot 业务后端

Java 21 + Spring Boot 4.1.3 + JDBC 业务后端，提供会话登录、文本型 PDF 导入、简历持久化及版本、删除、模型配置管理。不是完整画像／推荐执行系统。

## 本轮范围

- 注册、登录、退出、当前用户；密码 BCrypt 哈希、会话归属、CSRF 与来源校验。
- 手填简历创建、查询、不可变版本、版本冲突与幂等写入。
- 用户隔离；删除内容并保留必要墓碑，旧写入不能恢复已删资料。
- `/workspace` 聚合当前已实现业务状态，前端刷新能重新读取简历。
- 模型配置按用户隔离的 CRUD、历史版本、参数校验和密钥加密。
- PDFBox 3.0.8 提取文本型 PDF；持久化导入、规则草稿、原文核对与来源保留、幂等确认。

没有实现扫描件 OCR、Python AI 服务、真实模型调用、分析执行器、方向推荐或消息队列。工作区返回 `analysis=false`、`resumeImport=true`；创建分析仍返回 501，不伪装成功。PDF 支持范围、存储和资源限制详见 [PDF 导入说明](pdf-import.md)。

## 启动与工具

从项目根目录执行：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/bootstrap-java.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/backend.ps1 -Action run
```

脚本将官方 JDK 和 Maven 放入 .tools/，不修改系统安装。JDK 下载采用 Azul 官方元数据及 SHA256；Maven 用官方 SHA512 校验。初次下载 Maven 依赖需要网络，之后使用项目内缓存。

默认后端 http://127.0.0.1:8080，只绑定回环地址。使用 Java/Maven 系统环境也可以在项目根执行 `mvn -f backend/pom.xml spring-boot:run`。

前端联调：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/frontend.ps1 -Action dev -Mode api
```

访问前端地址创建账号；没有内置默认用户或通用管理员密码。账号最小密码长度 10，BCrypt 输入上限 72 字节。会话重启失效，数据仍保留；重新登录后读取数据库。

## 数据库

默认使用持久化 H2 文件 `backend/data/careerpilot`，用于本地联调，不是纯内存队列或临时 mock。`schema.sql` 初始化已实现的业务表；升级现有表结构后需加入版本化迁移，不能以 CREATE IF NOT EXISTS 替代生产迁移。

MySQL 切换：设置 `SPRING_PROFILES_ACTIVE=mysql` 和 DATABASE_URL、DATABASE_USER、DATABASE_PASSWORD，使用 schema-mysql.sql。当前没有本机 MySQL 服务，必须单独验收，不将 H2 测试宣称为 MySQL 测试。

数据库文件、日志、密钥与本地环境不提交 Git。默认 H2 用户仅适合回环地址开发，正式部署必须独立数据库账户、HTTPS、备份与保留策略。

## 模型配置

`OPENAI_COMPATIBLE` 是当前支持的配置协议，保存以下参数：

- 配置名称、服务根地址或 `/v1`、模型名称。
- 超时 5–120 秒、最大重试 0–3。
- 启用状态；启用前须配置 API 密钥。
- 每次修改生成递增版本，旧并发版本更新／删除返回冲突。

保存配置不调用模型，也不证明模型可用。本轮没有连接测试或真实供应商调用；超时、重试目前是配置值，执行器接入后才参与调用。

服务端需设置：

```text
MODEL_ENCRYPTION_KEY=<Base64 编码的 32 字节安全随机密钥>
MODEL_ALLOWED_HOSTS=<允许的精确域名，逗号分隔>
```

必须在自己的终端或秘密管理中设置，不能填写到前端 `VITE_*`、提交仓库或公开日志。保留加密主密钥，丢失或更换后旧密文无法解密；本轮没有主密钥轮换迁移。未设置主密钥仍可保存不含 API 密钥的停用配置，写入密钥则明确失败。

密钥 AES-GCM 加密，随机 nonce，并绑定用户与配置 ID。响应只含 hasApiKey、keyHint，不返回密钥原文、密文或尾部。编辑时 apiKey 缺省／null／空字符串保留原密钥；clearApiKey=true 移除当前密钥，同时应禁用配置。历史记录仍含过去版本密文，删除整个配置会清理历史；如需彻底移除过去密钥，应删除配置而非只清空当前字段。

地址限制为 HTTPS、精确域名白名单、允许路径、无 URL 用户信息／查询／片段，拒绝私网解析。此处验证不发 HTTP；后续连接模型仍需再次验证 DNS、阻止重定向与限制出站网络，不能认为保存校验已经解决 DNS rebinding。

## 已提供接口

全部返回 `{data,requestId}`，错误为 `{error:{code,message,retryable},requestId}`。

- `/auth/csrf`、`/auth/register`、`/auth/login`、`/auth/logout`、`/me`。
- `/workspace`、`/resumes`、`/resumes/{id}`、`/resumes/{id}/versions`、指定版本与删除。
- `/deletions/{id}`：数据库内容删除在事务内完成，包含简历版本、相关导入及待处理 PDF 二进制；不包含尚未实现的画像或推荐实体。
- `/resume-imports`：multipart 创建返回 202；`/{id}` 查询／删除，`/{id}/confirm` 确认保存。
- `/model-configs`、`/model-configs/{id}`、`/model-configs/{id}/versions`。
- `/analysis-tasks`：合法空列表；创建分析返回明确未实现。

写接口携带 `X-CSRF-TOKEN`；简历创建、保存、删除及导入上传、确认、删除另需 `Idempotency-Key`。用户 ID 从会话提取，不接受客户端指定归属。

## 验证

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/backend.ps1 -Action test
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/backend.ps1 -Action build
python backend/scripts/browser_check.py
```

浏览器脚本要求本地 API 与前端已启动、后端白名单允许 api.openai.com；只保存停用的示例配置，不调用模型，不使用真实密钥。模型模块单元／集成测试使用假密钥和固定公共 IP resolver，避免外部 DNS。

当前完成情况以实际测试输出为准。正式部署仍需密码／注册限流、账户恢复、HTTPS、安全审计、会话策略、生产迁移、MySQL、完整数据生命周期及后续任务执行器验收。
