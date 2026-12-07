# CareerPilot 前端

React + TypeScript + Vite 的独立网页前端，按现有最小必要设计和统一 Logo 实现。设计原型保留在 ../design/，本目录是可构建的页面工程。

## 启动

已配置 Node.js 的环境：

```text
npm ci
npm run dev
```

从项目根运行 Windows 脚本，可使用本轮已下载到 .tools/node/ 的独立 Node.js，不修改系统安装：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/frontend.ps1 -Action dev
```

本机尚未有运行工具时，先执行：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/bootstrap-node.ps1
```

初始化脚本下载官方 Node.js 24 Windows x64 包并校验官方 SHA256；本轮实际使用 24.23.0。未来运行脚本会解析 24 系列当时最新补丁，不保证同一补丁版本。.tools/ 不提交 Git。

开发服务默认只绑定 127.0.0.1，通常访问 http://127.0.0.1:5173/。若端口被占用，以终端输出为准。

## 数据模式

默认 `VITE_DATA_MODE=demo`：内存适配器，不上传或读取文件，不调用模型，刷新清除资料。页面有简短演示标识，禁止填真实简历。示例目录和规则匹配不代表实时招聘判断、用户隔离、可靠任务或真实数据删除。

`VITE_DATA_MODE=api`：使用同源 `/api/v1`，携带 Cookie 会话、幂等键及版本条件。真实请求失败只展示错误，不回退成演示成功。

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/frontend.ps1 -Action dev -Mode api
```

也可根据 .env.example 创建本地配置；不提交真实密钥。Vite 开发代理指向 `http://127.0.0.1:8080`。后端、身份、上传限制和业务接口尚未实现，本模式只提供适配边界，**未完成真实后端联调**。

## 页面与结构

- src/App.tsx：应用壳和七个页面，四个一级导航，无统计、公告、宣传或演示控制区。
- src/components/ResumeEditor.tsx：结构化多条教育、技能、项目、经历及链接，学历和日期、就近错误、增删。
- src/components/ResumePreview.tsx：固定结构预览，只展示非空材料。
- src/components/ResumeWorkspace.tsx：参考用户截图的模块导航、当前模块编辑和实时预览三栏；窄屏切换编辑／预览，唯一保存操作位于顶部，校验失败切回错误模块。
- src/store.tsx：工作区读取、操作锁、幂等键重用、任务轮询。
- src/domain.ts：前端类型草案，未替代阶段 A 的完整机器契约。
- src/services/demo.ts：隔离内存演示适配。
- src/services/http.ts：业务接口草案适配，不调用内部 AI 接口。
- src/validation.ts：最小保存要求、长度、邮箱、日期与链接校验。

Logo 直接从 ../design/assets/ 引入构建，网页与移动端使用同一个横版文件，不复制或重新绘制字标。

## 检查

```text
npm run typecheck
npm test
npm run build
npm run preview
```

Windows 根目录脚本支持 `-Action typecheck`、`test`、`build`、`preview`。依赖精确解析版本由 package-lock.json 记录，后续安装使用 npm ci。

已安装 Python Playwright 和 Edge 时，在开发服务启动后：

```powershell
python frontend/scripts/browser_check.py
```

浏览器截图生成到 test-results/，不提交这些测试产物。测试不写到用户界面。实际结果见 [验证记录](verification.md)。

三栏编辑器单独检查：`python frontend/scripts/resume_workspace_check.py --url <演示模式页面地址>`。测试模块切换、草稿保留、新增聚焦、重复校验失败及六种宽度。没有复制 Magic Resume 的代码、素材或字体；不新增主题、模板、富文本、AI 润色、自动保存或导出。

## 真实后端接入前的约定

以下响应仍需与后端确认，不能当成已冻结契约：

- 列表响应暂按 `{data:{items:[]}}` 解包；排序、分页及当前任务选择需明确。
- 简历详情暂期望提供完整 `versions[]` 与 currentVersionId；实际采用摘要时要逐版本读取。
- 画像暂期望提供 `currentConfirmedProfileVersionId`、`profileHeadRowVersion` 和 isStale。
- 导入响应暂期望 id、status、rowVersion；READY 草稿包含 content、sources。
- 当前页面只管理一份简历工作区；没有新增简历管理列表或目录后台。
- 来源映射、合法修订 DTO、删除进度及用户身份须在真实接口上验证。
- 全页刷新后未确认导入、独立画像草稿及历史选择的发现入口尚需后端返回聚合引用或资源路由支持；目前不能宣称 API 模式已具备完整恢复。
- 写入成功但回读失败时只提示重新读取，不再提交写入；写入结果未知时保留原请求目标和幂等键。

后续切片应先冻结这些数据契约再联调。真实文件校验、版本一致性、幂等、跨用户隔离及物理删除由后端裁决，不以浏览器演示代替验收。
