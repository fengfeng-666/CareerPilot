# 文本型 PDF 导入

## 支持范围

- Java PDFBox 3.0.8 提取文本，不调用外部模型、不执行 PDF 脚本、链接或附件。
- 文件不超过 2 × 1024 × 1024 字节，1–10 页，提取文字不超过 80000 UTF-16 字符；拒绝加密、禁止提取、损坏和无足够文本的 PDF。
- 混合文字／扫描页面只识别可提取文字，页面缺少文字时在草稿中提醒；无 OCR，不声称读取图片内容。
- 按位置排序提取，但不承诺双栏、表格或复杂布局的正确阅读顺序。
- 保守规则识别明确标签姓名、邮箱、中国大陆手机号、教育章节学校和明确标签专业／学历、技能章节的常见技术、明确标签项目／实习及 HTTP(S) 链接。不推测熟练程度、成果或未表达的状态。未识别内容仍在原文片段中，用户必须核对。
- 日期只接受明确标签下的完整 `YYYY-MM-DD`；年月、时间范围或“至今”不补造某天。无法找到明确姓名时展示名留空，确认前要求用户补齐。

## 接口契约

所有响应沿用 `{data,requestId}`；错误沿用安全错误封装。写请求使用登录会话、CSRF 和 `Idempotency-Key`，不能指定 ownerId。

- `POST /api/v1/resume-imports`：`multipart/form-data`，`file` 必填；已有简历时 `resumeId` 为当前所属简历。返回 202 及完整 ImportResource。上传幂等摘要包含实际文件 SHA-256 和目标简历，不依赖文件名。
- `GET /api/v1/resume-imports/{id}`：返回所属用户的导入状态。
- `GET /api/v1/workspace`：返回最新有效 `import`，现有前端轮询此接口，无需单独查询详情。
- `POST /api/v1/resume-imports/{id}/confirm`：JSON `{content,expectedRowVersion,expectedVersion?}`，`expectedVersion` 是已有简历的当前版本号，不是简历行版本。成功返回一个 ResumeVersion。
- `DELETE /api/v1/resume-imports/{id}`：删除导入草稿／私有数据；同键重试返回同一完成回执。已确认简历版本不因删除导入回执而删除，删除简历使用 `/resumes/{id}`。

ImportResource 字段：`id,status,rowVersion,content,sources,fieldSources,safeMessage`。`fieldSources` 是字段定位符到原文来源 ID 的映射；前端不提交或覆盖服务端来源。

状态为 `UPLOADED → PARSING → READY / FAILED`，READY 确认后为 CONFIRMED。相同内容重复／并发确认返回同一版本，不同内容不能重用已确认导入。FAILED 通过重新上传创建新导入。

常见错误包括 FILE_REQUIRED、FILE_TOO_LARGE、PDF_REQUIRED、PDF_INVALID、PDF_ENCRYPTED、PDF_PAGE_LIMIT、PDF_NO_TEXT、PDF_UNREADABLE_TEXT、PDF_TEXT_LIMIT、PDF_TIMEOUT、PDF_RESOURCE_LIMIT、IMPORT_NOT_READY、IMPORT_EXPIRED、VERSION_CONFLICT、RESOURCE_DELETED。解析失败的查询状态为 FAILED，通过 safeMessage 提示；上传校验失败直接返回 4xx。

## 存储、隐私与来源

- `cp_resume_import` 同步提供 H2／MySQL 建表脚本，只新增表，不改旧版本表。没有磁盘上传目录或公开文件链接；BLOB 只在工作者领取时读取，不随工作区轮询加载。
- 原文件解析完成或失败后清除。未确认草稿保留 24 小时；确认时清除草稿正文和原文件，简历不可变版本保留原文来源和字段证据。
- 每用户最多一份未确认导入；再次上传会替换并清除旧草稿，旧请求留下删除墓碑。原文片段按页保留，不提供虚构坐标，分段不切断 Unicode 代理对。
- 字段来源定位为 `/content/集合/条目ID/字段`，使用稳定条目 ID，而不是可变数组下标；它是应用字段定位符，不是标准 JSON Pointer 数组寻址。
- 原文为 FILE_EXTRACT，用户修改为 USER_CORRECTION 并引用原片段，新增无原文依据字段为 USER_INPUT。后续手动保存保留未改变字段的来源，原版本和原文不可被改写。
- 删除简历时，在同一数据库事务清除相关导入、当前未确认导入、PDF 二进制、版本内容及来源；保留无正文的必要墓碑。删除后旧上传和确认请求无法恢复内容。
- 24 小时过期由后台清理；服务关闭期间不会运行物理清理，重启后恢复。数据库备份及 H2 文件历史页不等同于可验证物理擦除；生产部署还需加密、备份和保留策略，不宣称已完成生产隐私验收。

## 执行与资源限制

- 两个并行工作者，数据库领取，禁止无界内存队列；启动、完成、超时及删除统一锁所属用户行，PDF 解析在事务外执行。
- 每份 PDF 启动独立子 JVM：128MB Java 堆、96MB metaspace、25 秒墙钟超时强制终止。父进程通过标准输入／输出传递文件和受限 JSON，不创建临时 PDF，不把简历放命令行。
- 子进程只提取页面文字，不启动 Spring、数据库或 Web 服务；原文和解析器日志不进入普通服务日志。资源限制不是操作系统沙箱，公网部署仍需独立低权限账户、网络隔离、上传限流及整体存储容量控制。
- 数据库执行截止为 30 秒；重启后 UPLOADED 再领取，超过截止的 PARSING 转失败；删除、超时或旧执行返回不会重新提交草稿。
- 后台关闭时终止解析线程及子进程。`careerpilot.resume-import.worker-enabled=false` 仅用于确定性服务测试，不应在正常运行关闭，否则上传会等待过期。
- 开发、测试使用当前 JVM 类路径；打包运行使用同一 Spring Boot JAR 的 `--pdf-extract-worker` 模式。必须使用 JDK／JRE 21 且允许启动 Java 子进程。

## 验证

从根目录运行 `scripts/backend.ps1 -Action test`，包括真实 multipart HTTP 上传、工作区轮询、确认、CSRF、大小限制，以及解析、来源、并发、墓碑和超时恢复测试。测试使用合成 PDF 与隔离 H2 内存库，不写日常数据库。MySQL、生产容器和真实用户简历质量仍需另外验收。
