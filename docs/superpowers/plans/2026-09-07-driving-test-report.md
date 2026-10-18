# 驾考一点通课程设计报告 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 生成一份保留成绩单首页空白版式、正文严格覆盖任务书六项内容并与当前项目验收证据一致的课程设计报告 DOCX。

**Architecture:** 继续使用已有 `tmp/report_builder.py` 生成正文、图表和运行截图；新增一个任务本地装配脚本，以成绩单参考 DOCX 为前缀，将其正文元素插入主体 DOCX，并保留主体文档的图片关系、样式、页眉页脚和页面设置。最后用结构审计、包清单和逐页渲染检查文档。

**Tech Stack:** Python 3.12 bundled runtime, `python-docx`, lxml/OOXML, existing Pillow figure builder, Word DOCX, packaged document audits and renderer.

---

### Task 1: 固化模板证据和设计记录

**Files:**
- Create: `docs/superpowers/specs/2026-09-07-driving-test-report-design.md`
- Create: `docs/superpowers/plans/2026-09-07-driving-test-report.md`
- Create: `tmp/report-template-artifact.md`
- Read only: `D:\Desktop\课设\专业方向综合实践\2023级专业方向综合实践报告.docx`

- [ ] **Step 1: 记录 retained reference 的不可变证据**

运行以下命令，记录 SHA-256、节属性、样式审计和模板页元素摘要：

```powershell
$ref = 'D:\Desktop\课设\专业方向综合实践\2023级专业方向综合实践报告.docx'
$py = 'C:\Users\ASUS\.cache\codex-runtimes\codex-primary-runtime\dependencies\python\python.exe'
$skill = 'C:\Users\ASUS\.codex\plugins\cache\openai-primary-runtime\documents\26.905.11957\skills\documents'
(Get-FileHash -Algorithm SHA256 $ref).Hash
& $py "$skill\scripts\section_audit.py" $ref
& $py "$skill\scripts\style_lint.py" $ref --json 'C:\Users\ASUS\IdeaProjects\DrivingTest\tmp\template-style-evidence.json'
```

预期证据：1 个 A4 竖版 section，左/右页边距 1.25 英寸、上/下页边距 1 英寸，参考文件 SHA-256 在装配后保持一致。

- [ ] **Step 2: 把模板契约写入 `tmp/report-template-artifact.md`**

记录参考文件绝对路径、SHA-256、1 个 section、A4 竖版页面、页边距、成绩单标题段落、成绩单信息表格、评分说明、保留的空白字段以及首页页眉页脚策略。明确首页只保留模板元素，不把个人信息或成绩写入表格。

- [ ] **Step 3: 检查计划覆盖任务书要求**

逐项确认生成器包含系统简介、技术特点、分层用例图、类图、活动图、状态图、顺序图、运行界面、功能测试、安全性、兼容性、压力、容量、统计、部署、总结、参考文献和二次验收表；缺少的项在生成器中补齐。

### Task 2: 用当前项目证据刷新报告正文

**Files:**
- Modify: `tmp/report_builder.py`
- Read only: `README.md`, `springboot/pom.xml`, `vue/package.json`, `deploy/docker-compose.yml`, `output/report-figures/*.png`, current test reports.

- [ ] **Step 1: 更新报告日期和验证基线**

将正文、题目页和测试摘要统一为当前报告日期 `2026年9月7日`；把测试结果更新为后端 352/352、前端 49 个文件 438/438、Vite 2424 个模块且退出码 0。不要把 Sass legacy、Vite CJS、大 chunk 和 Vue 属性警告写成不存在；把它们放入测试限制和改进建议。

- [ ] **Step 2: 保留验收边界的条件性表述**

维持或补充以下表述：Windows 7/8/10、Linux、百度浏览器、360 浏览器未在当前环境复现；真实万级数据库容量、JMeter 并发拐点、现场 Postman SQL 注入记录和目标服务器部署启动需要二次验收。为每一项提供操作步骤、采集指标和验收判据，不虚构通过数据。

- [ ] **Step 3: 生成主体文档并确认主体内容完整**

调用 `build_figures()` 和正文构建函数，将主体文档写入 `tmp/驾考一点通_课程设计报告主体_正文.docx`。检查主体含 11 张图、所有一级标题、所有附录表格和当前日期，主体不包含成绩单表格。

### Task 3: 以成绩单首页为前缀装配最终 DOCX

**Files:**
- Create: `tmp/assemble_report_with_transcript.py`
- Create: `output/驾考一点通_课程设计报告主体_含成绩单首页.docx`
- Read only: `D:\Desktop\课设\专业方向综合实践\2023级专业方向综合实践报告.docx`
- Read only: `tmp/驾考一点通_课程设计报告主体_正文.docx`

- [ ] **Step 1: 使用主体 DOCX 作为包基础**

加载主体文档和 retained reference，深拷贝 reference 的 `word/document.xml` body 子元素（不含 reference 的末尾 `w:sectPr`），按“首页段落/成绩单表格/首页空白段落/分页符/主体正文”的顺序插入主体文档 body 开头。这样主体文档已有的图片、媒体、关系、样式和字段不丢失。

- [ ] **Step 2: 清空成绩单个人信息和成绩字段**

装配时检查成绩单表格的姓名、性别、学号、班级、电话、综合成绩和成绩等级对应单元格只包含标签或空白；若模板单元格存在任何值，删除值但保留标签、表格边框、合并关系和评分说明。

- [ ] **Step 3: 设置页面与首页页眉页脚**

保留主体文档的最后 `sectPr`，确认 A4 竖版和参考页边距；设置 `different_first_page_header_footer`，首页页眉页脚为空，正文继续使用报告主体页眉、页脚和 PAGE 字段。更新 core properties 的标题为“驾考一点通——驾考服务管理系统的设计与实现”，备注说明为含成绩单首页的报告主体。

- [ ] **Step 4: 运行生成命令**

在首次 DOCX 写入前运行一次文档技能操作标记：

```powershell
$node = 'C:\Users\ASUS\.cache\codex-runtimes\codex-primary-runtime\dependencies\node\bin\node.exe'
& $node 'C:\Users\ASUS\.codex\plugins\cache\openai-primary-runtime\documents\26.905.11957\skills\documents\container_tools\mark_artifact_operation_started.mjs' --operation-kind create --expected-output-count 1 --output-format docx
```

然后运行生成器和装配器，最终输出只交付 `output/驾考一点通_课程设计报告主体_含成绩单首页.docx`。

### Task 4: 结构、证据和模板保真校验

**Files:**
- Inspect: `output/驾考一点通_课程设计报告主体_含成绩单首页.docx`
- Inspect: `tmp/report-template-artifact.md`
- Create: `tmp/report-qa-20260907/` internal QA outputs.

- [ ] **Step 1: 检查正文结构和首页字段**

用 bundled `python-docx` 和 OOXML 读取最终文档，确认第一个非空段落为成绩单标题，至少 1 个成绩单表格存在，题目和摘要出现在分页后的主体，正文一级标题顺序为“摘要、一、系统简介、二、技术特点、三、功能概述与需求建模、四、系统设计模型、五、系统实现与测试、六、总结、参考文献、附录 A、附录 B、附录 C”。

- [ ] **Step 2: 运行文档审计**

运行 `section_audit.py`、`style_lint.py`、`heading_audit.py` 和 `images_audit.py`。预期最终文档保留 1 个 A4 竖版 section，至少 11 个内嵌图像，图片关系没有断裂；发现的直接格式化来自成绩单模板时记录为模板保留项。

- [ ] **Step 3: 核对模板未被修改**

重新计算 reference 的 SHA-256，与 Task 1 记录一致；对 reference 文件执行 `git diff --no-index` 不是必要条件，哈希一致即可证明未写回模板。

### Task 5: 逐页渲染和交付检查

**Files:**
- Create: `tmp/report-qa-20260907/render/`
- Final: `output/驾考一点通_课程设计报告主体_含成绩单首页.docx`

- [ ] **Step 1: 渲染 DOCX**

运行 packaged `render_docx.py` 生成所有 `page-*.png`，必要时使用 `--verbose --emit_pdf`。若 bundled renderer 报缺少 LibreOffice，读取完整错误日志并定位可用的 bundled `soffice`；在渲染成功前不宣称版式验收通过。

- [ ] **Step 2: 检查每一页**

逐页检查：成绩单表格没有裁切；正文标题、表格、图表和运行截图没有重叠或溢出；图注紧随图表；长表格有重复表头或自然分页；页眉页脚不出现在成绩单首页；中文字体和符号无缺字。

- [ ] **Step 3: 形成最终验收结论**

只有在结构审计、证据核对、模板哈希、渲染 PNG 和工作区最终文件检查均通过后，交付 DOCX，并明确说明当前环境不能替代的 Windows 7/8/10、Linux、百度/360 浏览器、万级数据和真实并发拐点验收项。
