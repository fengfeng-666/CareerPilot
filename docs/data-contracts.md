# 数据契约与状态机

状态：建议契约 v0.1，未冻结、未生成迁移或校验器。接口见[接口设计](api-design.md)，执行规则见[AI 工作流](ai-workflow.md)。

本文件提出阶段 A 的开发输入。JSON 示例均为合成数据；完整 JSON Schema、OpenAPI 和数据库迁移须在实施时生成并验证，不能把示例当作完整规格。

## 1. 公共约定

| 项目 | 建议约定 |
|---|---|
| 契约版本 | schemaVersion 使用 `0.1` 表示本草案；冻结前不视为兼容承诺 |
| 标识 | 对外为不可预测的字符串 ID；算法待定，不依靠 ID 隐蔽性替代鉴权 |
| 时间 | UTC、ISO 8601；前端按本地时区展示 |
| 字段名 | 对外 JSON 使用 camelCase；数据库命名由迁移规范统一 |
| 缺失信息 | 集合使用空数组；未知标量使用 null；空字符串不代表否定结论 |
| 归属与状态 | ownerId、状态、确认人、来源类型等可信元数据由后端产生，不接受用户伪造 |
| 并发控制 | 已保存版本不可变；可变聚合／任务使用 rowVersion 和条件更新 |
| 数值与长度 | 文本、数组、上传和响应均有可配置上限；具体值冻结契约时确认 |
| 外部链接 | 仅保存与展示允许的 URL，不自动访问，不赋予 Agent 浏览权限 |

所有私有 ID 的引用必须属于同一用户、合法父对象和指定输入快照。客户端不能通过在 JSON 中填入“confirmed”或“verified”来提升可信程度。

## 2. 简历结构 ResumeContent

| 字段 | 说明 | 最小约束 |
|---|---|---|
| basic | displayName、contact.email、contact.phone 等 | 保存时 displayName 非空；联系方式可不填且不用于方向分析 |
| education[] | id、school、major、degree、studyStatus、startDate、endDate | 项 ID 稳定；在读／毕业状态仅来自用户填写，允许 UNKNOWN |
| skills[] | id、name、selfReportedLevel、practiceDescription | 自述掌握程度，不由模型擅自升级 |
| projects[] | id、name、goal、role、technologies[]、work、outcomes[] | 无成果可为空，不填虚构数字 |
| experiences[] | id、type、organization、role、work、outcomes[]、日期 | 实习或其他经历；允许无实习 |
| links[] | id、label、url | 可选；只存储，不自动抓取或验证作品 |

studyStatus 建议为 IN_STUDY、GRADUATED、OTHER、UNKNOWN。用户自述程度可先使用受长度约束的文字，避免强制映射为能力分。

保存校验只要求内容结构有效，不要求项目、实习或联系方式齐全。只有显示名的稀疏简历也可以保存；分析时如实指出信息不足。完全空的保存请求返回字段错误，不能保存无结构对象。

### 合成示例：手工制作简历版本

下例是服务端保存后的结果，不是允许客户端填写全部元数据的请求：

```json
{
  "schemaVersion": "0.1",
  "id": "rv_demo_1",
  "resumeId": "resume_demo",
  "versionNo": 1,
  "previousVersionId": null,
  "entryType": "MANUAL",
  "originalFileId": null,
  "content": {
    "basic": {
      "displayName": "合成样例同学",
      "contact": { "email": null, "phone": null }
    },
    "education": [],
    "skills": [
      {
        "id": "skill_1",
        "name": "Java",
        "selfReportedLevel": "课程学习过",
        "practiceDescription": null
      }
    ],
    "projects": [],
    "experiences": [],
    "links": []
  },
  "sources": [
    {
      "id": "src_demo_1",
      "originType": "USER_INPUT",
      "medium": "FORM",
      "locator": { "jsonPointer": "/content/skills/0/selfReportedLevel" },
      "text": "课程学习过",
      "assertionBasis": "USER_REPORTED",
      "verificationStatus": "NOT_INDEPENDENTLY_VERIFIED",
      "derivedFromSourceIds": []
    }
  ],
  "fieldSources": [
    {
      "jsonPointer": "/content/skills/0/selfReportedLevel",
      "sourceIds": ["src_demo_1"]
    }
  ]
}
```

字段与来源数组在实际保存时应覆盖所有非空、会用于分析的字段。示例为最小关系演示，不表示只需存一个来源。数组条目 ID 用于后续版本对齐；jsonPointer 总是指向所在不可变快照，数组重排后生成新的映射。

## 3. 证据与来源 SourceFragment

来源片段包含：

- id：不可变来源 ID，由后端分配。
- originType：FILE_EXTRACT、USER_INPUT、USER_CORRECTION、CLARIFICATION。
- medium：PDF_TEXT、FORM 或 ANSWER；不表示独立核验程度。
- locator：原文页码及文本区间，或所在快照的 jsonPointer／questionId。
- text：支持结论所必需的片段，不默认附整份简历。
- assertionBasis：首版简历材料为 USER_REPORTED。
- verificationStatus：首版默认 NOT_INDEPENDENTLY_VERIFIED。
- derivedFromSourceIds：修改前材料的来源引用；允许空数组，不把修改标成原文。

PDF 页码从 1 开始；如实现 offset，必须明确基于保存的规范化页文本，使用 Unicode 码点的 `[start, end)` 区间，Java 与 Python 通过含中文和 emoji 的样例验证一致性。无法可靠定位时保留页码和片段，不伪造坐标。

用户把解析错误“JavaScript”修正为“Java”时，新增 USER_CORRECTION 来源并保留旧片段关联；不能修改原文让它看起来从未抽错。用户确认仅表示认可表述，不把材料变成独立验证的事实。

分析证据读取范围仅包含指定简历版本、已保存补充回答及合法的画像修正来源。联系方式、无关个人信息、其他任务或用户的片段不得进入模型证据集。

## 4. 导入草稿

2026-12-07 首个文本型 PDF 实现暂存私有数据库二进制，不使用独立 fileId 表；解析完成即清除二进制，确认后清除草稿，未确认草稿保留 24 小时。实际响应为 ImportResource，`fieldSources` 使用稳定条目 ID 的应用字段定位符，不是标准 JSON Pointer 的数组下标。完整实现契约见 [PDF 导入说明](../backend/pdf-import.md)，下表其余字段是扩展设计参考。

ResumeImport 与最终简历版本分开保存：

| 字段 | 说明 |
|---|---|
| id、ownerId、fileId | 导入记录归属与私有文件引用 |
| status | UPLOADED → PARSING → READY / FAILED；READY 确认后为 CONFIRMED |
| extractedText、draftContent、sources、fieldSources | 待核对结果；只对归属用户开放，普通日志禁用 |
| errorCode、safeMessage | 解析失败分类，不直接透传解析器或模型异常 |
| confirmedResumeVersionId | 成功确认后写入，重复确认不得生成多个版本 |
| parseExecutionId、parseStartedAt、parseDeadlineAt | 当前解析执行及超时裁决；不复用 AI 任务执行权 |
| rowVersion、createdAt、expiresAt | 并发与未确认草稿保留策略 |

只允许对 READY 草稿确认；CONFIRMED 同参数重复确认返回同一个版本。失败记录可重新上传创建新导入，不在原记录伪装成功。删除所属资料后任何状态都不可再转为 CONFIRMED。

导入恢复建议：UPLOADED 可由恢复扫描重新领取；PARSING 超时或失去执行进程后转 FAILED，提示重新上传，不永久卡在处理中。开始解析、提交草稿和超时失败都以 rowVersion／parseExecutionId 条件更新并检查删除标记；旧解析返回不能覆盖新状态。具体截止时间待 D04 确认。

## 5. 画像 ProfileVersion

| 字段 | 说明 |
|---|---|
| id、resumeVersionId、previousVersionId | 所属输入及画像修订链 |
| baseConfirmedProfileVersionId | 创建草稿所依据的当前确认版本，首次可为 null；用于确认时防止覆盖更新 |
| originTaskId | 产生草稿的任务；修订继承来源关系 |
| status | DRAFT / CONFIRMED；不能由模型设置 CONFIRMED |
| conclusions[] | 背景、技能、实践证据等结论 |
| preferences | 用户明确表达的兴趣、意愿等，未表达保留未知 |
| unknowns[] | 未知信息、对判断的影响及可选补充问题 |
| sources[] | 本版本可引用的安全证据片段快照 |
| confirmedAt、confirmedBy | 仅后端在用户确认操作中写入 |

每条结论的建议结构：

```json
{
  "id": "claim_demo_1",
  "category": "SKILL",
  "statement": "用户自述在课程中学习过 Java，工程实践情况待补充。",
  "basis": "简历技能字段记录课程学习，未提供相关项目。",
  "evidenceRefs": ["src_demo_1"],
  "sourceTypes": ["USER_INPUT"],
  "isInference": false,
  "userConfirmation": "PENDING",
  "verificationStatus": "NOT_INDEPENDENTLY_VERIFIED"
}
```

userConfirmation 为 PENDING、CONFIRMED、REJECTED。修订版可以保留拒绝痕迹供溯源，但推荐输入只含当前认可的有效结论，不包含被拒绝的旧推断。用户确认整个画像前，所有参与推荐的结论应已明确认可；不认可的内容须移除或标为 REJECTED。

preferences 建议包含 interests[]、locationPreference、jobIntent，每个已填写条目保存 value、sourceId 和 USER_EXPLICIT 来源。无偏好是合法输入，推荐不得替用户决定偏好。

修订不修改旧 ProfileVersion：创建新的 DRAFT，再由用户确认生成新的 CONFIRMED 版本。等待确认的任务在事务中更新 draftProfileVersionId；成功任务的后续修正通过 DIRECTION_ONLY 重新推荐。画像内容、偏好或确认标记变化都进入新版本。

每个 ResumeVersion 建议有一个 ProfileHead，保存 currentConfirmedProfileVersionId（可为 null）和 rowVersion。“当前已确认画像”指该头记录引用的版本，且 ResumeVersion 仍是所属简历当前版本，不能按创建时间猜测。

草稿确认必须原子检查：目标是预期草稿、baseConfirmedProfileVersionId 仍等于当前确认版本、ProfileHead 的行版本匹配；任务内确认另检查任务等待态及当前草稿。成功后创建确认版并更新 ProfileHead。另一标签页已确认不同修订时返回 VERSION_CONFLICT，不能把旧基线修订静默覆盖上去；需用户显式合并／重新修订。

## 6. 澄清 ClarificationRound

建议保存 id、taskId、roundNo、questions[]、answers[]、status、createdAt、answeredAt。问题有 id、target、reason、required、allowUnknown；回答保存 questionId、answerText、answerStatus 和来源片段。

- answerStatus 为 ANSWERED 或 UNKNOWN；用户可以表示不知道、暂不提供。
- 拒绝补充不代表能力缺失，仍需带未知项生成保守画像；信息极少时可生成空有效结论和未知项说明，不强行推荐。
- 回答追加为任务输入快照，不隐式改写用户已保存简历。
- 每轮提交只允许当前等待轮次，答案保存与任务重新排队在同一事务中完成。
- 必须有轮次上限；达到上限后保留未知，不无休止追问。具体上限待 D14 确认。

## 7. 方向目录与推荐

### DirectionCatalog / CatalogSnapshot

目录条目保存 directionId、version、name、description、requirements[]、references[]、referenceStatus、updatedAt。要求条目有 requirementId、说明和证据期待。

每个 reference 保存 title、url 或内部材料标识、publisher（如已知）、accessedAt、适用范围。referenceStatus 建议为 DOCUMENTED_REFERENCE / NEEDS_VERIFICATION；有引用不意味着已经证明实时招聘需求。

CatalogSnapshot 是不可变条目版本列表。确认画像后、方向步骤首次排队前，后端冻结目录快照并保存到任务；DIRECTION_ONLY 在创建任务时冻结。执行时只读取该快照，不随目录更新替换内容。没有可用参考时不得声称实时需求，必要时产生零候选并说明。

### DirectionRecommendation

推荐批次保存 id、taskId、profileVersionId、catalogSnapshotId、candidates[]、emptyReason、disclaimer。

每个候选包含 directionId、catalogEntryVersion、工作内容、supportingReasons[]、gaps[]、unknowns[]、suggestedQuestions[]。支持理由引用画像结论和目录要求；每个理由必须能沿版本链追溯。

gaps 中的 assessment 建议为 UNKNOWN_EVIDENCE 或 EXPLICIT_MISMATCH：

- UNKNOWN_EVIDENCE：没有相关材料，不能说用户不会。
- EXPLICIT_MISMATCH：用户明确表达的条件与方向参考条件不一致，必须提供双方引用。

支持不足或偏好不匹配时可返回零候选，不强制凑数。禁止适配百分比、录用概率、薪资保证或学校层次决定论。

### UserDirectionSelection

独立保存 id、ownerId、profileVersionId、catalogSnapshotId、recommendationId（可选）、selectedDirectionIds[]、decision、previousSelectionId、createdAt。

decision 为 SELECTED、DECLINED、DEFERRED：

- SELECTED 至少选一个，可以多个。
- DECLINED / DEFERRED 为显式拒绝／暂不选，selectedDirectionIds 为空。
- 可选择当前目录快照中的非推荐方向，需明确是用户主动选择。
- 不因系统推荐而自动创建选择，不因重新分析覆盖历史选择；过期输入的选择仅作为历史展示。

## 8. 分析任务 AnalysisTask

| 字段 | 说明 |
|---|---|
| id、ownerId、type | FULL_ANALYSIS / DIRECTION_ONLY |
| resumeVersionId | 创建时绑定，之后不可替换 |
| inputProfileVersionId | DIRECTION_ONLY 创建时绑定；FULL_ANALYSIS 在确认检查点绑定 |
| catalogSnapshotId | 首次方向步骤前绑定，之后不可替换 |
| status、step、rowVersion | 状态机、下一待执行／等待步骤、并发控制 |
| executionId、leaseExpiresAt、heartbeatAt | 当前执行权和过期恢复，等待态不持有租约 |
| attempt、nextRunAt | 自动执行尝试与调度时间；每步骤有限重试 |
| draftProfileVersionId、clarificationRoundId | 当前人工等待所关联对象 |
| checkpointRefs | 已校验并落库的阶段产物，不保存模型 token 流 |
| schemaVersion、workflowVersion、promptVersion、modelConfigVersion | 复现所需版本；模型配置不含密钥 |
| failureCode、safeMessage | 对用户安全可读的失败反馈 |
| retryOfTaskId、createdAt、finishedAt | 手动重试链和生命周期 |
| retryContextSnapshotRef | 如继承失败任务的用户补充，引用新任务自己的输入快照及来源映射 |

建议 step：READ_EVIDENCE、CHECK_GAPS、WAIT_CLARIFICATION、BUILD_PROFILE、WAIT_PROFILE_CONFIRMATION、LOAD_CATALOG、BUILD_DIRECTIONS、COMPLETE。具体编排冻结前通过测试确认。

### 状态机

WAITING_CONFIRMATION 是为需求中的画像确认节点新增的建议状态，不是原清单已确认的枚举。

| 当前状态 | 事件／条件 | 下一状态 |
|---|---|---|
| QUEUED | 原子取得执行权 | RUNNING |
| QUEUED | 用户取消／资料删除 | CANCELLED |
| RUNNING | 需要必要补充并保存问题 | WAITING_INPUT |
| RUNNING | 保存合法画像草稿，等待用户 | WAITING_CONFIRMATION |
| RUNNING | 推荐结果通过校验且事务提交 | SUCCEEDED |
| RUNNING | 可重试异常／租约过期，仍有预算 | QUEUED |
| RUNNING | 不可重试／预算耗尽 | FAILED |
| RUNNING | 用户取消／资料删除 | CANCELLED |
| WAITING_INPUT | 保存当前轮回答，包括 UNKNOWN | QUEUED |
| WAITING_CONFIRMATION | 保存确认版本与目录快照，推进方向步骤 | QUEUED |
| WAITING_INPUT / WAITING_CONFIRMATION | 用户取消／资料删除 | CANCELLED |

SUCCEEDED、FAILED、CANCELLED 均为终态，不直接重新变为 RUNNING。用户手动重试创建新任务并填写 retryOfTaskId；自动重试是未进入终态前的同任务重新排队。

手动重试建议固定继承语义：

- 确认画像前失败：新 FULL_ANALYSIS 绑定原简历版本，将已保存的用户补充复制为新任务输入快照并保留来源关系，从 READ_EVIDENCE 重跑；不把未确认的模型结论当可信输入。
- 确认画像后方向失败：新 DIRECTION_ONLY 复用原确认画像与原目录快照，从 LOAD_CATALOG 开始，不丢弃用户订正或重复要求确认。
- DIRECTION_ONLY 失败：同样复用原确认画像与目录快照。
- 原简历／确认画像已过期、被删除或快照不可用时拒绝重试，不静默切换输入；用户另行发起新分析。需要最新目录时也应新建普通任务而非重试。

复制补充时创建新任务合法证据 ID 并保留 derivedFromSourceIds；旧任务本身的任意证据不能直接越过任务边界引用。响应明确返回实际新任务类型及继承输入。

- FULL_ANALYSIS 未确认画像前不得 SUCCEEDED，完整任务的成功意味着方向步骤已完成（零候选也可为合法结果）。
- DIRECTION_ONLY 从已确认且当前的画像进入方向步骤，不得创建画像草稿或改写画像。
- 草稿修订在 WAITING_CONFIRMATION 中不改变状态，但须更新行版本和当前草稿引用。
- 简历变更后旧等待任务不能通过补充／确认恢复，返回 STALE_INPUT；可取消并针对新版本创建任务。
- 过期运行任务在未取消、未删除且执行权仍有效时可保存历史结果，读取时 isStale=true，不替代当前结果。
- 只有持有有效执行权的结果才能提交；迟到事件不能让终态倒退。

## 9. 建议存储实体与约束

以下是逻辑实体，不是已经创建的表。最终 SQL 需落到具体 MySQL 版本并进行迁移测试。

| 实体 | 核心关系／约束 |
|---|---|
| User | 身份与账户状态，身份方案待定 |
| Resume | ownerId、currentVersionId、rowVersion、删除标记 |
| ResumeVersion | 唯一 `(resumeId, versionNo)`，不可变内容及来源 |
| ResumeFile / ResumeImport | 私有对象键、导入状态与归属；不能公开物理路径 |
| AnalysisConsent | 告知版本、供应商处理说明、用户确认时间 |
| AnalysisTask | 输入引用、状态、执行权、恢复信息 |
| ClarificationRound | 唯一 `(taskId, roundNo)` |
| ProfileVersion | 输入版本、修订链、确认元数据 |
| ProfileHead | 每个 resumeVersionId 唯一，当前确认版指针与 rowVersion |
| DirectionCatalog / CatalogSnapshot | 条目版本不可变，快照仅引用已保存版本 |
| DirectionRecommendation | 输入画像、目录快照；每个有效任务最终推荐批次至多一个 |
| UserDirectionSelection | 主动决策与历史，不覆盖系统推荐 |
| IdempotencyRecord | 唯一 `(ownerId, operation, key)`，请求摘要与安全结果引用 |
| TaskEvent | 唯一 `(taskId, eventId)`；执行 ID、事件摘要与已处理结果 |
| TaskCheckpoint | 唯一有效 `(taskId, step, checkpointRevision)`，安全的阶段产物引用 |
| DeletionJob | 删除范围、物理清理步骤、重试、进度与最小墓碑 |
| OutboxEvent | 仅接入消息队列时需要；事务内写入，独立投递 |

使用索引支持 ownerId 查询、可执行任务查询 `(status, nextRunAt)`、租约过期扫描及版本定位。不能只靠应用代码宣称幂等，唯一约束、事务和冲突处理要共同落地。

删除墓碑不保留简历内容；幂等记录和事件记录仅保留安全摘要与必要标识。删除后重放旧幂等键不能返回已删结果，也不能重建内容。数据库支持的外键／事务只覆盖数据库内关系，文件删除需持久化补偿。

事件处理顺序：先校验服务身份、事件所属任务及删除状态，再检查已有 eventId。已处理且摘要一致只返回安全回执，即使执行租约已过期；不同摘要冲突。仅未处理的新事件继续校验当前 executionId、租约、步骤和状态后提交。重放不再次写入内容或推进状态；服务认证失效仍拒绝。
