# 接口设计

状态：建议接口 v0.1，未实现；不是可调用的 API 文档。完整 OpenAPI 应在阶段 A 冻结，字段含义见[数据契约](data-contracts.md)。

## 1. 通用约定

- 用户接口前缀建议 `/api/v1`；身份从服务端验证的会话或令牌提取，不从请求 body 的 ownerId 提取。
- 内部接口建议 `/internal/v1`；服务认证与任务级授权独立于用户会话，不能暴露给浏览器。
- JSON 使用 UTF-8；时间和命名遵循数据契约。
- 简历、画像、补充、推荐、文件和选择均须校验归属及父子关系。
- 创建任务、确认导入、提交回答、确认画像、保存选择、删除、手动重试等写操作使用 `Idempotency-Key`。
- 新版本保存和草稿修订同时要求 expectedVersion／expectedRowVersion，防止覆盖别人或同用户另一标签页的更新。
- 列表采用有界分页，具体页数和长度限制在选型后冻结。

### 响应示例（合成）

```json
{
  "data": {
    "taskId": "task_demo_1",
    "status": "QUEUED",
    "resumeVersionId": "rv_demo_1"
  },
  "requestId": "request_demo_1"
}
```

### 错误示例（合成）

```json
{
  "error": {
    "code": "STALE_INPUT",
    "message": "简历已更新，请基于当前版本重新分析。",
    "retryable": false,
    "fieldErrors": []
  },
  "requestId": "request_demo_2"
}
```

不透传模型原文、文件路径、堆栈或其他用户资源是否存在。

| HTTP | 使用情形 |
|---|---|
| 200 / 201 | 查询／同步写入成功；创建资源为 201 |
| 202 | 已持久化异步任务或删除请求，不表示处理已完成 |
| 400 / 422 | 格式或字段不合法；枚举与结构约定冻结时统一 |
| 401 | 未登录或身份失效 |
| 403 | 当前已验证身份无该类操作权限；不用于暴露他人的私有资源 |
| 404 | 资源不存在或不属于当前用户 |
| 409 | 并发冲突、非法状态、同幂等键不同请求或过期输入 |
| 410 | 已确认归属后发现资源已删除；其他用户仍返回 404 |
| 413 / 415 | 上传超限／格式不支持 |
| 429 | 超过频率或预算限额 |
| 503 | 暂时服务不可用；是否可重试由 error.retryable 决定 |

## 2. 幂等与并发

后端在事务中保存 `(ownerId, operation, key)` 和规范化请求摘要。相同键及相同参数返回同一资源／结果；相同键不同参数返回 IDEMPOTENCY_CONFLICT，不生成第二个有效任务或版本。

operation 包含目标资源和动作，避免不同简历或不同补充轮次相互复用。请求摘要计算方式、保留周期在契约冻结时确定；草案不声称永久幂等。

资源删除后只保留必要的最小记录，旧请求重放返回 RESOURCE_DELETED，不能回放带个人信息的旧响应。无原结果可用且记录已过保留期时，按明确的产品策略处理，不能偷偷重建已删除资源。

expectedVersion 指保存前的简历当前版本；expectedRowVersion 指任务或可变聚合的并发版本。冲突返回 VERSION_CONFLICT，前端刷新并让用户决定，不自动覆盖。

## 3. 身份与分析告知

具体登录／注册接口不预设，待 D03 选型。可提供 `GET /me` 返回当前已验证用户的最小信息。

建议：

| 方法与路径 | 用途 |
|---|---|
| `GET /analysis-notice` | 获取当前告知版本、处理目的、必要数据、供应商与保留规则说明 |
| `POST /analysis-consents` | 用户确认当前告知，保存 noticeVersion 与同意时间 |

真实模型启用前必须有准确告知。旧同意是否适用于新供应商由政策决定；不得仅因前端按钮被点击就跳过后端检查。

## 4. 简历制作与版本

| 方法与路径 | 请求要点 | 结果 |
|---|---|---|
| `POST /resumes` | content；Idempotency-Key | 创建 Resume 和首个保存版本 |
| `GET /resumes` | 分页参数 | 当前用户简历概要，不带整份原文 |
| `GET /resumes/{resumeId}` | 无 | 当前版本、历史概要、rowVersion |
| `POST /resumes/{resumeId}/versions` | content、expectedVersion | 新不可变版本；原版本保留 |
| `GET /resumes/{resumeId}/versions/{versionId}` | 无 | 指定版本与来源映射 |
| `DELETE /resumes/{resumeId}` | 幂等键、确认删除 | 202，DeletionJob 与删除中状态 |
| `GET /deletions/{deletionId}` | 无 | 当前用户删除进度、安全错误及完成状态 |

请求只包含用户可编辑内容和允许的来源关联。客户端不得设置 ownerId、versionNo、确认人或独立核验标记；后端校验来源关联属于合法快照。

### 保存请求示例（合成）

```json
{
  "expectedVersion": 1,
  "content": {
    "basic": {
      "displayName": "合成样例同学",
      "contact": { "email": null, "phone": null }
    },
    "education": [],
    "skills": [],
    "projects": [],
    "experiences": [],
    "links": []
  }
}
```

创建首个简历不传 expectedVersion；上述用于追加版本。保存显示名有效但信息稀疏的结构后，AI 可要求补充，不把它视为“高质量完整简历”。

## 5. 文件导入

2026-12-07 文本型 PDF 切片已落地。实际接口与支持范围以 [PDF 导入说明](../backend/pdf-import.md) 和源码为准；无 OCR、LLM、原文件下载或独立 `/draft` 接口。

| 方法与路径 | 请求／响应要点 |
|---|---|
| `POST /resume-imports` | multipart file；可选合法 resumeId；校验后 202，返回完整 ImportResource（id、status、rowVersion 等） |
| `GET /resume-imports/{importId}` | 归属用户查看 PARSING / READY / FAILED 等状态及安全失败说明 |
| `POST /resume-imports/{importId}/confirm` | 修正后的 content、expectedRowVersion；追加现有简历时带 expectedVersion，来源由服务端生成 |
| `DELETE /resume-imports/{importId}` | 清理导入草稿和文件；已确认简历版本仍通过所属简历删除流程处理 |

确认成功返回同一 ResumeVersion，并将导入设为 CONFIRMED，清除导入正文，保留版本内必要来源。多次确认不能生成多个版本。上传、解析和用户核对为不同步骤；无足够文本时导入转为 FAILED，并在 safeMessage 中明确说明不支持 OCR、建议手工填写。

服务重启后扫描未完成导入：UPLOADED 重新领取；PARSING 超时或执行丢失转 FAILED 并允许重传。解析返回以 parseExecutionId 和行版本裁决，检查删除标记，不能让过期解析恢复已失败／已删除草稿。

第一版只展示原文片段，不提供原文件下载。未来如增加文件访问，须归属校验，不返回服务器物理路径或永久公开 URL。

## 6. 分析任务与澄清

| 方法与路径 | 请求要点／行为 |
|---|---|
| `POST /analysis-tasks` | type、resumeVersionId；DIRECTION_ONLY 另带 profileVersionId；校验当前输入与分析告知后 202 |
| `GET /analysis-tasks/{taskId}` | status、step、rowVersion、等待对象引用、结果引用、isStale、错误信息 |
| `GET /analysis-tasks` | 当前用户的有界列表，可按 resumeId 过滤 |
| `POST /analysis-tasks/{taskId}/cancel` | expectedRowVersion；撤销执行权，终态不反向修改 |
| `POST /analysis-tasks/{taskId}/retry` | 仅 FAILED；按固定继承规则检查输入，创建新任务，返回实际类型与 retryOfTaskId |
| `GET /analysis-tasks/{taskId}/clarifications/{roundId}` | 仅当前任务所属用户读取问题与已保存回答 |
| `POST /analysis-tasks/{taskId}/clarifications/{roundId}/answers` | answers[]、expectedRowVersion；当前 WAITING_INPUT 轮次才可提交 |

创建 FULL_ANALYSIS 时可以没有偏好，不从简历推断偏好；偏好在画像确认前由用户明确填写。DIRECTION_ONLY 必须引用该用户、该简历当前版本的当前已确认画像。任务从创建起固定输入，不自动切换到新简历。

回答可使用 `answerStatus: "UNKNOWN"`；提交后存为新的输入来源并原子重新排队。过期轮次返回 CLARIFICATION_CONFLICT。重复提交同幂等键仅恢复一次，不能在 RUNNING 状态重复追加。

GET 返回的 isStale 是依据当前版本计算的展示字段，不是可由用户设置的数据库状态。

重试不接受替换简历／画像的参数：确认前失败时复制已保存用户回答为新任务证据快照，重跑 FULL_ANALYSIS；确认后方向失败时新建 DIRECTION_ONLY，复用原确认画像和目录快照。过期输入拒绝，需要最新输入／目录时另行创建普通任务。详见数据契约的手动重试规则。

## 7. 画像查看、修订与确认

| 方法与路径 | 请求要点／行为 |
|---|---|
| `GET /profiles/{profileVersionId}` | 指定画像、证据、修订来源、状态、isStale，以及同属简历版本的当前确认引用与 ProfileHead.rowVersion |
| `POST /profiles/{profileVersionId}/revisions` | 结论修正、拒绝标记、明确偏好及修改理由；关联等待任务时带 expectedRowVersion |
| `POST /profiles/{profileVersionId}/confirm` | expectedDraftProfileVersionId、expectedConfirmedProfileVersionId、expectedProfileHeadRowVersion；关联等待任务另带 taskId、expectedRowVersion |

修订返回新 DRAFT，不原地覆盖。等待确认的完整任务同时更新 draftProfileVersionId；不能拿任意历史草稿替换当前任务草稿。

确认生成新 CONFIRMED 版本：保存用户确认元数据，对已拒绝结论不作为推荐输入。FULL_ANALYSIS 仅能确认当前等待草稿，并在同一事务中保存 inputProfileVersionId、目录快照和 QUEUED 的方向检查点。

expectedDraftProfileVersionId 必须等于目标草稿；expectedConfirmedProfileVersionId 是确认前 ProfileHead 的当前引用，首次可为 null；expectedProfileHeadRowVersion 保护独立确认和任务内确认的并发。后端还检查草稿修订基准未过期；第二个标签页确认旧基线草稿时返回 VERSION_CONFLICT，不按时间覆盖新订正。

已成功任务的画像可创建修订并独立确认；不复活旧任务。用户再创建 DIRECTION_ONLY。偏好修改同样需要新画像版本，旧推荐因此过期。

对过期简历的画像不允许确认或恢复任务，返回 STALE_INPUT。已确认版本的重复确认同键返回原结果；不因多次点击产生多个版本。

## 8. 目录、推荐与方向选择

| 方法与路径 | 请求要点／行为 |
|---|---|
| `GET /direction-catalog` | 无参数读取当前目录；传 catalogSnapshotId 则返回该不可变快照的完整条目和来源状态 |
| `GET /recommendations/{recommendationId}` | 候选、支持依据、缺口、未知项、免责声明、输入版本与 isStale |
| `POST /direction-selections` | profileVersionId、catalogSnapshotId、recommendationId（可选）、decision、selectedDirectionIds |
| `GET /direction-selections` | 用户选择历史与当前适用性，独立于系统推荐 |

选择时检查当前画像、快照及方向 ID 的合法关系；允许多选或选择该快照中的非推荐方向。DECLINED / DEFERRED 不要求方向 ID，不等同失败。旧输入不可新增“当前有效选择”，历史只读。

推荐选择页面始终按 recommendation.catalogSnapshotId 读取完整目录快照，包含非推荐条目，不能把最新目录混入旧推荐。历史快照读取仍只公开目录参考数据，不泄露引用该快照的其他用户任务。

目录维护不是普通用户权限。首版可由受控种子数据／迁移维护，不要求额外建设后台管理页面；禁止模型自由新增方向名称冒充目录条目。

## 9. Java 与 Python 的内部协议

服务端认证方式待 D13。每次执行发放绑定 taskId、executionId、允许步骤、输入版本和过期时间的任务级凭据，不赋予任意用户数据查询权。

### Java 调用 Python

建议 `POST /internal/v1/executions` 接收 taskId、executionId、step、输入与检查点引用、契约／工作流／模型配置版本；不包含联系方式、原始文件 URL 或数据库凭据。返回 202 仅表示接收执行，不表示业务成功。相同 executionId 重复请求不得启动并行的有效执行。

### Python 调用 Java

| 方法与路径 | 约束 |
|---|---|
| `GET /internal/v1/tasks/{taskId}/evidence` | 仅该任务固定输入及已授权补充，返回脱敏证据快照 |
| `GET /internal/v1/tasks/{taskId}/catalog` | 仅任务已绑定的目录快照，未到方向步骤拒绝读取 |
| `POST /internal/v1/tasks/{taskId}/heartbeat` | 校验当前 executionId 与租约，终态／取消不可续租 |
| `POST /internal/v1/tasks/{taskId}/events` | 校验事件、执行权、步骤、归属、输入与删除状态，事务保存 |

Python 的“工具读取”封装这些接口，不是模型拿到内网通用 HTTP 客户端。模型只能从当前授权内容中选择，不能提供其他用户 ID 或任意 URL。

### 事件建议结构

```json
{
  "eventId": "event_demo_1",
  "executionId": "execution_demo_1",
  "step": "BUILD_PROFILE",
  "eventType": "PROFILE_DRAFT_READY",
  "schemaVersion": "0.1",
  "payload": {
    "conclusions": [],
    "unknowns": [
      {
        "topic": "工程实践",
        "reason": "当前材料未提供项目细节，不能判断工程实践程度。"
      }
    ]
  }
}
```

事件类型建议为 CLARIFICATION_REQUIRED、PROFILE_DRAFT_READY、DIRECTIONS_READY、EXECUTION_FAILED。模型和 Python 不能发送“用户确认”事件；可信确认只发生在用户业务接口中。

后端先验证服务身份、事件的任务绑定和删除状态，再处理 eventId：已处理且摘要相同返回无个人内容的已接收回执，不重新执行，即使原租约已过期；同 ID 不同内容返回 EVENT_CONFLICT。尚未处理的新事件才检查当前 executionId 和状态，旧执行返回 EXECUTION_EXPIRED；未授权来源返回 INVALID_EVIDENCE_REF。删除后的重放返回 RESOURCE_DELETED，服务认证失效仍拒绝。只有首次接受并持久化事件后才能改变状态。

## 10. 错误码建议

VALIDATION_ERROR、VERSION_CONFLICT、STALE_INPUT、INVALID_TASK_STATE、IDEMPOTENCY_CONFLICT、CLARIFICATION_CONFLICT、INVALID_EVIDENCE_REF、CATALOG_UNAVAILABLE、MODEL_TIMEOUT、MODEL_OUTPUT_INVALID、EXECUTION_EXPIRED、EVENT_CONFLICT、RESOURCE_DELETED、TEXT_NOT_EXTRACTABLE、FILE_TYPE_UNSUPPORTED。

超时和格式失败是否自动重试取决于剩余预算与步骤策略。retryable=true 不代表客户端可以无上限重放；客户端对创建任务等写操作必须复用原幂等键。
