# CareerPilot 前端

Vue 3 单文件组件 + TypeScript + Vite，手写轻量 CSS。`frontend/` 是唯一业务前端；`../design/` 保留品牌素材与历史原型，不参与业务运行。

## 启动与构建

Node.js >= 22.12（项目脚本使用本地 Node.js 24）。在本目录执行：

```text
npm ci --include=dev
npm run dev
npm run typecheck
npm test
npm run build
```

`typecheck` 使用 `vue-tsc` 同时检查 TypeScript 和 Vue 模板。依赖精确版本由 `package-lock.json` 锁定，不再依赖 React、ReactDOM 或 React 构建插件。

Windows 根目录可直接双击 `start.cmd`，启动真实 API 模式；启动器准备工具、安装锁定依赖并启动前后端。详情见[项目说明](../README.md)。

单独启动演示：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/frontend.ps1 -Action dev -Mode demo
```

单独启动 API 前端（需另行启动后端）：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File scripts/frontend.ps1 -Action dev -Mode api
```

开发代理默认指向 `http://127.0.0.1:8080`，支持 `-ApiPort` 或 `CAREERPILOT_API_PROXY_TARGET`。前端默认地址为 `http://127.0.0.1:5173`。不要在 `VITE_*` 配置中保存密钥。

## 结构与职责

- `src/App.vue`：应用壳、可收缩侧栏、移动导航、统一页头与页面装配。
- `src/pages/`：八个现有业务页面及应用对话框内容，按页面分开，避免堆在入口。
- `src/composables/useCareerPilot.ts`：草稿、保存基线、版本冲突、业务动作及未保存保护。
- `src/composables/useRoute.ts`：轻量 Hash 路由，不另引入路由框架。
- `src/store.ts`：可测试的工作区快照、重复提交锁、幂等重试、轮询与会话隔离。
- `src/components/`：简历编辑／预览／工作区、原生对话框、登录和模型配置。
- `src/resumeSections.ts`：单一章节定义，编辑与导航共用。
- `src/domain.ts`：现有前端业务类型；不替代未来完整的机器契约。
- `src/auth.ts`、`src/services/`：认证、Demo／HTTP Gateway、模型配置 API；与页面展示分离。
- `src/validation.ts`：字段校验和安全链接。
- `src/styles.css`：品牌、字体、间距与控件变量、容器响应式和滚动布局；不叠加新旧主题。

Logo 直接引用 `../design/assets/`，不复制字标或引入外部字体／UI 组件库。

## 交互动效

- 桌面侧栏在 200px 与 64px 之间平滑伸缩，主内容同步移动；导航文字淡入／淡出，Logo 交叉淡化，折叠箭头旋转。
- 伸缩按钮在展开时位于 Logo 右侧同一行，收缩后回到 Logo 下方原居中位置；按钮位置平滑切换，导航列表不随之上下跳动。
- 页面切换轻量淡入，弹窗与遮罩短入场，按钮、导航和表单状态平滑过渡；统一以 180ms 为基准，不延迟页面卸载或弹窗关闭。
- 移动端保留底部导航；系统开启“减少动画”时关闭所有动画与过渡。

## 能力边界

- `demo`：内存合成演示；支持导入样例、澄清、画像核对及方向选择。不是 AI，不上传设备文件，不持久化简历。
- `api`：Cookie 会话 + CSRF；已接入注册登录、简历保存／版本／删除和模型配置。请求失败不回退成演示成功。
- 真实文件解析、画像执行器和推荐尚未实现；保存模型配置不会自动调用模型。
- 当前只管理一份简历工作区，不新增简历列表或后台目录管理。
- 简历保存生成新版本。写入响应不确定时沿用幂等键；确定已提交但回读失败时先重读，不重复写入。
- 未保存简历／画像／导入编辑在站内切页时保留；刷新关闭有提醒，退出前确认。模型配置在放弃草稿前确认。草稿不会持久化到浏览器存储。

## 浏览器回归

已安装 Python Playwright 和 Edge，并启动演示前端后，在根目录执行：

```powershell
python frontend/scripts/browser_check.py --url http://127.0.0.1:5173/
python frontend/scripts/resume_workspace_check.py --url http://127.0.0.1:5173/
python frontend/scripts/vue_layout_check.py --url http://127.0.0.1:5173/
python frontend/scripts/ui_experience_check.py --only demo --demo-url http://127.0.0.1:5173/
```

API 交互回归使用 `ui_experience_check.py --only api --api-url <API模式前端地址>`，拦截全部 API 请求，不创建真实账号或调用模型。布局专项包含九种视口、短桌面高度及 CSS zoom 压力测试；CSS zoom 不等于真实浏览器缩放／手机实测。

截图写入 `test-results/`，不提交测试产物。实际执行结果和未验证项见[验证记录](verification.md)。浏览器演示不能代替数据库、跨用户权限、真实模型或完整 MVP 验收。
