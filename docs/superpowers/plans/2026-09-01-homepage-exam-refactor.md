# 首页与科目一/科目四答题体验重构 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将公共首页重构为以“开始练题 / 找驾校”为主任务的智能进度台，并把科目一、科目四练习与实战模拟升级为状态清晰、可反馈、可持久化收藏标记的响应式答题工作区。

**Architecture:** 保留 `HomePage.vue` 和 `MockExamPanel.vue` 作为兼容入口，但把首页的展示区块、考试展示层和考试状态逻辑拆成职责单一的 Vue 组件与 composable。后端继续使用服务端 opaque `sessionId` 和题目快照，新增仅允许练习模式调用的即时判题接口、服务端学员题目动作接口，并让交卷结果返回兼容旧记录的逐题详情。首页页面层只负责编排、身份恢复、公共/学员数据加载和弹窗状态，不直接处理答题业务。

**Tech Stack:** Vue 3 Composition API、Vite、Element Plus、Pinia、Axios、Vitest、`@vue/test-utils`、Playwright、Spring Boot 3.2.5、Java 17、MyBatis-Plus、MySQL、Jackson。

---

## 0. 实施边界与现有工作区保护

**Files:**
- Reference: `C:/Users/ASUS/IdeaProjects/DrivingTest/docs/superpowers/specs/2026-09-01-homepage-exam-refactor-design.md`
- Reference: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/views/HomePage.vue`
- Reference: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/MockExamPanel.vue`
- Reference: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/main/java/com/jiakao/ydt/service/MockExamService.java`

- [x] **Step 1: 建立本任务的文件清单并记录初始状态**

  在开始实现前运行：

  ```powershell
  git status --short --branch
  rg --files vue/src springboot/src/main/java springboot/src/test database/migrations | rg "(HomePage|MockExam|Question|WrongBook|biz\.js|assets|migration)"
  ```

  预期：确认当前分支为 `codex/driving-rag-phase2`，保留工作区中已经存在的用户修改；不得运行 `git reset --hard`、`git checkout --`、递归删除或清理未纳入本计划的文件。

  本计划范围外的内容保持不变：不迁移 Vue/Vite/Element Plus/Pinia，不重做后台工作台，不增加跨刷新恢复未完成考试，不接入正式考试报名、交管平台同步或支付，不把答案/解析加入 start 响应，不清理与首页和科目一/四答题无关的数据库或 AI/RAG 改动。

- [x] **Step 2: 将新增文件分阶段加入提交，避免混入已有改动**

  每个任务的提交只允许包含该任务列出的测试、实现和迁移文件；使用 `git diff -- <path>` 检查改动后再提交。已有 `HomePage.vue`、`MockExamPanel.vue`、`MockExamService.java` 的修改视为前置工作，后续只在确有必要的行上继续编辑。

---

## 1. 建立视觉 tokens、本地主视觉素材和公共数据适配层

**Files:**
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/assets/imgs/home-hero.jpg`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/assets/imgs/home-hero-source.txt`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/assets/css/global.css`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/assets/css/index.scss`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/assets/css/tokens.test.js`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/features/home/homeData.js`
- Test: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/features/home/homeData.test.js`

- [x] **Step 1: 先写首页数据适配失败测试**

  创建测试，锁定首页不依赖后端字段顺序、不会把游客当成学员、并能从已有响应计算统计和个人摘要：

  ```js
  import { describe, expect, it } from 'vitest'
  import {
    buildHomePersona,
    buildPublicStats,
    normalizeRankings,
  } from './homeData'

  describe('home data adapters', () => {
    it('builds a guest persona without private learning claims', () => {
      expect(buildHomePersona({ token: '', user: null, enrollment: null, wrongBook: null, latestExam: null }))
        .toMatchObject({ kind: 'GUEST', displayName: '游客', wrongCount: null, latestScore: null })
    })

    it('builds a student persona from profile, enrollment, wrong book and latest record', () => {
      expect(buildHomePersona({
        token: 'token',
        user: { nickname: '小林', roleCode: 'STUDENT', learningStage: 2 },
        enrollment: { enrolled: true, schoolName: '安心驾校', coachName: '李教练' },
        wrongBook: { total: 7 },
        latestExam: { score: 92, subject: 1, createTime: '2026-09-01T10:00:00' },
      })).toMatchObject({
        kind: 'STUDENT', displayName: '小林', learningStage: 2, wrongCount: 7,
        latestScore: 92, enrollmentLabel: '安心驾校 · 李教练',
      })
    })

    it('uses only public list lengths for homepage statistics', () => {
      expect(buildPublicStats({
        schools: [{ id: 1 }, { id: 2 }],
        schoolRank: [{ id: 1 }],
        coachRank: [{ id: 3 }, { id: 4 }, { id: 5 }],
        reviews: [{ id: 9 }],
      })).toEqual({ schools: 2, coaches: 3, reviews: 1 })
    })

    it('normalizes a failed ranking response to an isolated retryable state', () => {
      expect(normalizeRankings({ value: null, error: new Error('offline') }))
        .toEqual({ items: [], loading: false, error: 'offline' })
    })
  })
  ```

- [x] **Step 2: 运行测试确认适配层尚不存在**

  Run: `cd vue; npm test -- --run src/features/home/homeData.test.js`

  Expected: FAIL because `homeData.js` and its exported functions do not exist.

- [x] **Step 3: 实现最小首页数据适配层**

  在 `homeData.js` 中实现纯函数，保持字段读取兼容：

  ```js
  export function buildHomePersona({ token, user, enrollment, wrongBook, latestExam }) {
    const student = Boolean(token && user?.roleCode === 'STUDENT')
    return {
      kind: student ? 'STUDENT' : token ? 'OTHER' : 'GUEST',
      displayName: student ? (user.nickname || user.username || '学员') : token ? (user?.nickname || user?.username || '用户') : '游客',
      learningStage: student ? user?.learningStage || 1 : null,
      wrongCount: student ? Number(wrongBook?.total || 0) : null,
      latestScore: student && latestExam ? Number(latestExam.score || 0) : null,
      latestExamSubject: student ? latestExam?.subject || null : null,
      enrollmentLabel: student && enrollment?.enrolled
        ? [enrollment.schoolName, enrollment.coachName].filter(Boolean).join(' · ')
        : student ? '尚未报名驾校' : null,
      enrolled: student ? Boolean(enrollment?.enrolled) : null,
    }
  }

  export function buildPublicStats({ schools = [], schoolRank = [], coachRank = [], reviews = [] }) {
    return { schools: schools.length, coaches: coachRank.length, reviews: reviews.length }
  }

  export function normalizeRankings({ value, error }) {
    return { items: Array.isArray(value) ? value : [], loading: false, error: error?.message || null }
  }
  ```

- [x] **Step 4: 运行适配层测试确认通过**

  Run: `cd vue; npm test -- --run src/features/home/homeData.test.js`

  Expected: PASS with four tests.

- [x] **Step 5: 先写视觉 tokens 失败测试，再写入全局基础样式**

  在真正修改 CSS 前先创建 `tokens.test.js`，读取 `global.css` 并锁定五个关键颜色 token；先运行这条测试时应因 token 缺失失败：

  ```js
  import { readFileSync } from 'node:fs'
  import { fileURLToPath } from 'node:url'
  import { describe, expect, it } from 'vitest'

  const globalCss = readFileSync(fileURLToPath(new URL('./global.css', import.meta.url)), 'utf8')

  describe('homepage visual tokens', () => {
    it('contains the approved driving-service palette', () => {
      expect(globalCss).toContain('--ydt-navy: #0b2034')
      expect(globalCss).toContain('--ydt-blue: #4f7cf2')
      expect(globalCss).toContain('--ydt-mint: #45c9a7')
      expect(globalCss).toContain('--ydt-page: #f4f7fa')
      expect(globalCss).toContain('--ydt-border: #dbe5ed')
    })
  })
  ```

  Run: `cd vue; npm test -- --run src/assets/css/tokens.test.js`

  Expected: FAIL because the approved tokens are not yet present.

  在 `global.css` 的 `:root` 增加统一变量，并在 `index.scss` 将 Element Plus primary/success/warning/danger 对齐到设计稿：

  ```css
  :root {
    --ydt-ink: #152b42;
    --ydt-navy: #0b2034;
    --ydt-navy-soft: #12344e;
    --ydt-blue: #4f7cf2;
    --ydt-mint: #45c9a7;
    --ydt-orange: #f2ad61;
    --ydt-danger: #d96c6c;
    --ydt-page: #f4f7fa;
    --ydt-surface: #ffffff;
    --ydt-border: #dbe5ed;
    --ydt-muted: #7890a4;
  }
  ```

  把公共页面默认背景和可交互焦点统一为 `--ydt-page`、`--ydt-ink`、`--ydt-blue`；保留现有后台侧栏 tokens，避免重做后台整体视觉。

  运行：`cd vue; npm test -- --run src/assets/css/tokens.test.js`

  Expected: PASS with one test；确认公共页面变量已落在全局 CSS，Element Plus 主题色仍能正常编译。

- [x] **Step 6: 准备并核验本地 hero 图片**

  使用 `imagegen` skill 生成一张自然光、清晰可辨识的真实摄影风格驾培场景：成年学员坐在驾驶位，教练在副驾驶进行指导，画面包含方向盘和中控但不出现可识别品牌、车牌或个人信息；构图将人物放在画面右侧，左侧保留低细节区域供文字叠加，比例 4:3。将生成的位图保存为 `home-hero.jpg`，并在 `home-hero-source.txt` 写入：`Source: generated with OpenAI ImageGen; prompt: realistic driving-school lesson inside a modern compact car, adult learner in driver's seat, instructor in passenger seat, natural daylight, clear faces but no identifiable person, no logos, no license plates, right-weighted composition, 4:3.` 不使用外部 URL，避免许可信息不完整。

  运行：

  ```powershell
  Get-Item vue/src/assets/imgs/home-hero.jpg | Select-Object FullName,Length
  ```

  预期：文件存在且大小大于 0；后续组件用 `loading="eager"`、描述性 `alt`、固定宽高比和加载失败 fallback。

- [x] **Step 7: 提交视觉基础变更**

  ```powershell
  git add vue/src/assets/css/global.css vue/src/assets/css/index.scss vue/src/assets/css/tokens.test.js vue/src/assets/imgs/home-hero.jpg vue/src/assets/imgs/home-hero-source.txt vue/src/features/home/homeData.js vue/src/features/home/homeData.test.js
  git diff --cached --check
  git commit -m "feat: add homepage visual tokens and data adapters"
  ```

---

## 2. 增加练习模式即时判题契约并补齐安全测试

**Files:**
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/main/java/com/jiakao/ydt/dto/MockAnswerCheckRequest.java`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/main/java/com/jiakao/ydt/dto/MockAnswerCheckVO.java`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/main/java/com/jiakao/ydt/dto/MockExamDetailVO.java`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/main/java/com/jiakao/ydt/service/MockExamService.java`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/main/java/com/jiakao/ydt/controller/MockExamController.java`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/main/java/com/jiakao/ydt/dto/MockExamResultVO.java`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/test/java/com/jiakao/ydt/service/MockExamSessionTest.java`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/test/java/com/jiakao/ydt/controller/MockExamControllerContractTest.java`

- [x] **Step 1: 先写即时判题失败测试**

  在 `MockExamSessionTest` 增加如下测试数据构造和用例；因为当前 `MockExamService` 构造器已经有七个参数，新增依赖时同步更新 `setUp()`，不要破坏已有会话测试：

  ```java
  @Test
  void practiceSessionCanReturnAnswerAndAnalysisWithoutReturningThemAtStart() {
      MockStartRequest start = new MockStartRequest();
      start.setSubject(1);
      start.setMode("SEQUENTIAL");
      start.setQuestionCount(2);
      BizQuestion first = questions.get(1L);
      first.setAnalysis("看清标志边框再判断");
      var started = service.start(null, start);

      assertThat(started.getQuestions().get(0).getAnswer()).isNull();
      assertThat(started.getQuestions().get(0).getAnalysis()).isNull();
      session = capturedSession();
      when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);

      MockAnswerCheckRequest request = new MockAnswerCheckRequest();
      request.setSessionId(started.getSessionId());
      request.setSubject(1);
      request.setQuestionId(1L);
      request.setUserAnswer("A");

      var checked = service.check(null, request);
      assertThat(checked).extracting("questionId", "userAnswer", "correct", "correctAnswer", "analysis", "chapter")
          .containsExactly(1L, "A", true, "A", "看清标志边框再判断", "交通标志");
  }

  @Test
  void simulationSessionCannotBeCheckedDuringTheExam() {
      session = activeSession("simulation", null, List.of(1L, 2L));
      session.setMode("SIMULATION");
      when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
      MockAnswerCheckRequest request = checkRequest("simulation", 1L, "A");

      assertThatThrownBy(() -> service.check(null, request))
          .isInstanceOf(BusinessException.class).hasMessageContaining("实战模拟");
  }

  @Test
  void checkRejectsQuestionOutsideTheServerSnapshotAndWrongSubject() {
      session = activeSession("token", null, List.of(1L, 2L));
      when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);

      assertThatThrownBy(() -> service.check(null, checkRequest("token", 999L, "A")))
          .isInstanceOf(BusinessException.class).hasMessageContaining("题目不属于当前考试");

      MockAnswerCheckRequest wrongSubject = checkRequest("token", 1L, "A");
      wrongSubject.setSubject(4);
      assertThatThrownBy(() -> service.check(null, wrongSubject))
          .isInstanceOf(BusinessException.class).hasMessageContaining("科目");
  }

  private MockAnswerCheckRequest checkRequest(String sessionId, Long questionId, String answer) {
      MockAnswerCheckRequest request = new MockAnswerCheckRequest();
      request.setSessionId(sessionId);
      request.setSubject(1);
      request.setQuestionId(questionId);
      request.setUserAnswer(answer);
      return request;
  }
  ```

  再增加交卷详情兼容测试：

  ```java
  @Test
  void submitResultContainsAnalysisAndLegacyDetailJsonStillParses() throws Exception {
      BizQuestion first = questions.get(1L);
      first.setAnalysis("先观察后视镜");
      first.setChapter("安全驾驶");
      MockStartRequest start = new MockStartRequest();
      start.setSubject(1);
      start.setMode("SEQUENTIAL");
      start.setQuestionCount(2);
      var started = service.start(null, start);
      session = capturedSession();
      when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
      when(sessionMapper.markSubmittedIfActive(any(), any(), any())).thenReturn(1);

      var result = service.submitGuest(submit(started.getSessionId(), 1L, "A", 2L, "A"));
      assertThat(result.getDetails()).hasSize(2);
      assertThat(result.getDetails().get(0).getAnalysis()).isEqualTo("先观察后视镜");

      BizMockExam legacy = new BizMockExam();
      legacy.setDetailJson("[{\"question_id\":1,\"user_answer\":\"B\",\"right\":false}]");
      assertThat(service.toResultVo(legacy).getDetails().get(0))
          .extracting("questionId", "userAnswer", "correct")
          .containsExactly(1L, "B", false);
  }
  ```

  更新 `question(...)` 测试工厂给 `chapter` 设置 `交通标志`，并保证 `activeSession(...)` 的 `mode` 默认是 `RANDOM`：

  ```java
  question.setChapter("交通标志");
  result.setMode("RANDOM");
  ```

  新增构造器 mock 不影响 `sessionMapper` 验证。

- [x] **Step 2: 运行后端测试确认失败**

  Run: `cd springboot; .\mvnw.cmd -Dtest=MockExamSessionTest test`

  Expected: FAIL because the request/response types and `MockExamService.check(...)` do not exist.

- [x] **Step 3: 定义 DTO，保持 start 不泄露答案**

  `MockAnswerCheckRequest` 使用 `@NotBlank sessionId/userAnswer`、`@NotNull subject/questionId`；`MockAnswerCheckVO` 包含 `questionId`、`userAnswer`、`correct`、`correctAnswer`、`analysis`、`chapter`，不返回题库内部实体。

  ```java
  @Data
  public class MockAnswerCheckRequest {
      @NotBlank(message = "考试会话不能为空")
      private String sessionId;
      @NotNull(message = "科目不能为空")
      private Integer subject;
      @NotNull(message = "题目不能为空")
      private Long questionId;
      @NotBlank(message = "答案不能为空")
      private String userAnswer;
  }
  ```

  `MockAnswerCheckVO` 的完整字段实现为：

  ```java
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public class MockAnswerCheckVO {
      private Long questionId;
      private String userAnswer;
      private boolean correct;
      private String correctAnswer;
      private String analysis;
      private String chapter;
  }
  ```

  `MockExamDetailVO` 使用 Lombok `@Data`，字段固定为：

  ```java
  @Data
  public class MockExamDetailVO {
      private Long questionId;
      private String userAnswer;
      private String correctAnswer;
      private Boolean correct;
      private String title;
      private String analysis;
      private String chapter;
  }
  ```

- [x] **Step 4: 在服务中复用会话校验并只允许练习模式判题**

  在 `MockExamService` 添加：

  ```java
  @Transactional(readOnly = true)
  public MockAnswerCheckVO check(Long userId, MockAnswerCheckRequest req) {
      if (req == null) throw new BusinessException("判题内容不能为空");
      BizMockExamSession session = requireSession(userId, req.getSessionId(), req.getSubject());
      if (!"RANDOM".equals(session.getMode()) && !"SEQUENTIAL".equals(session.getMode())) {
          throw new BusinessException("实战模拟交卷后统一查看结果");
      }
      Set<Long> ids = parseQuestionIds(session.getQuestionIdsJson());
      if (!ids.contains(req.getQuestionId())) {
          throw new BusinessException("题目不属于当前考试");
      }
      Map<Long, BizQuestion> questionMap = fetchQuestionMap(req.getSubject(), List.of(req.getQuestionId()));
      BizQuestion question = QuestionQueryService.questionById(questionMap, req.getQuestionId());
      if (question == null) throw new BusinessException("题目无效: " + req.getQuestionId());
      String userAnswer = normalizeAnswer(req.getUserAnswer());
      String correctAnswer = normalizeAnswer(question.getAnswer());
      MockAnswerCheckVO vo = new MockAnswerCheckVO();
      vo.setQuestionId(question.getId());
      vo.setUserAnswer(userAnswer);
      vo.setCorrect(userAnswer.equals(correctAnswer));
      vo.setCorrectAnswer(correctAnswer);
      vo.setAnalysis(question.getAnalysis());
      vo.setChapter(question.getChapter());
      return vo;
  }
  ```

  `requireSession` 已检查 opaque token、用户归属、subject、ACTIVE、过期；`fetchQuestionMap` 再检查科目。不要把 `answer` 或 `analysis` 加入 `QuestionExamVO`。

- [x] **Step 5: 扩展交卷 detail JSON 和结果 VO**

  `grade(...)` 的每一行增加 `analysis` 和 `chapter`，并将 `right` 与 `correct` 同时写入以兼容已有统计工具；`MockExamResultVO` 增加 `List<MockExamDetailVO> details`，字段为 `questionId`、`userAnswer`、`correctAnswer`、`correct`、`title`、`analysis`、`chapter`。`toResultVo(GradedExam, ...)` 解析当前 grade 的 detail JSON 为 `details`；`toResultVo(BizMockExam)` 解析旧 JSON，缺字段保留 null，解析失败返回空列表而不是白屏。

  解析逻辑必须保持旧记录兼容：

  ```java
  private List<MockExamDetailVO> parseDetails(String detailJson) {
      if (detailJson == null || detailJson.isBlank()) return List.of();
      try {
          JsonNode root = objectMapper.readTree(detailJson);
          if (!root.isArray()) return List.of();
          List<MockExamDetailVO> details = new ArrayList<>();
          for (JsonNode row : root) {
              MockExamDetailVO detail = new MockExamDetailVO();
              detail.setQuestionId(row.has("questionId") ? row.get("questionId").longValue()
                      : row.has("question_id") ? row.get("question_id").longValue() : null);
              detail.setUserAnswer(textOrNull(row, "userAnswer", "user_answer"));
              detail.setCorrectAnswer(textOrNull(row, "correctAnswer", "correct_answer"));
              detail.setCorrect(row.has("correct") ? row.get("correct").asBoolean()
                      : row.has("right") ? row.get("right").asBoolean() : null);
              detail.setTitle(textOrNull(row, "title"));
              detail.setAnalysis(textOrNull(row, "analysis"));
              detail.setChapter(textOrNull(row, "chapter"));
              details.add(detail);
          }
          return details;
      } catch (Exception ignored) {
          return List.of();
      }
  }
  ```

  `textOrNull(JsonNode, String...)` 只读取存在且非空的文本字段；不要因为旧 JSON 缺字段而抛出异常。

- [x] **Step 6: 添加控制器公开和学员 check 端点**

  ```java
  @PostMapping("/public/check")
  public R<MockAnswerCheckVO> publicCheck(@Valid @RequestBody MockAnswerCheckRequest req) {
      return R.ok(mockExamService.check(null, req));
  }

  @PostMapping("/check")
  @PreAuthorize("hasRole('STUDENT')")
  public R<MockAnswerCheckVO> check(@Valid @RequestBody MockAnswerCheckRequest req) {
      return R.ok(mockExamService.check(SecurityUtils.requireUser().getId(), req));
  }
  ```

  控制器契约测试用反射确认两个路径、`@PreAuthorize("hasRole('STUDENT')")` 和 `@Valid` 均存在，并直接 mock service 验证 public check 传递 `null` userId。

- [x] **Step 7: 运行后端测试**

  ```powershell
  cd springboot
  .\mvnw.cmd -Dtest=MockExamSessionTest,MockExamControllerContractTest test
  ```

  Expected: PASS；同时确认 start 的序列化结果不含 `answer`、`analysis`，check 结果只包含当前题目所需字段。

- [x] **Step 8: 提交即时判题契约**

  ```powershell
  git add springboot/src/main/java/com/jiakao/ydt/dto/MockAnswerCheckRequest.java springboot/src/main/java/com/jiakao/ydt/dto/MockAnswerCheckVO.java springboot/src/main/java/com/jiakao/ydt/dto/MockExamDetailVO.java springboot/src/main/java/com/jiakao/ydt/dto/MockExamResultVO.java springboot/src/main/java/com/jiakao/ydt/service/MockExamService.java springboot/src/main/java/com/jiakao/ydt/controller/MockExamController.java springboot/src/test/java/com/jiakao/ydt/service/MockExamSessionTest.java springboot/src/test/java/com/jiakao/ydt/controller/MockExamControllerContractTest.java
  git diff --cached --check
  git commit -m "feat: add secure practice answer checking"
  ```

---

## 3. 持久化学员收藏/标记，并向 start 返回当前动作状态

**Files:**
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/database/migrations/V20260901__question_actions.sql`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/database/migrations/R20260901__question_actions.sql`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/database/jiakao_yidiantong.sql`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/main/java/com/jiakao/ydt/entity/BizQuestionAction.java`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/main/java/com/jiakao/ydt/mapper/BizQuestionActionMapper.java`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/main/java/com/jiakao/ydt/dto/MockQuestionActionRequest.java`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/main/java/com/jiakao/ydt/dto/MockQuestionActionVO.java`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/main/java/com/jiakao/ydt/dto/MockStartResponse.java`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/main/java/com/jiakao/ydt/service/MockExamService.java`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/main/java/com/jiakao/ydt/controller/MockExamController.java`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/test/java/com/jiakao/ydt/service/MockExamActionTest.java`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/test/java/com/jiakao/ydt/controller/MockQuestionActionControllerTest.java`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/springboot/src/test/java/com/jiakao/ydt/database/QuestionActionMigrationTest.java`

- [x] **Step 1: 先写学员动作服务失败测试**

  用 `BizQuestionActionMapper` mock 锁定三条规则：非学员不会进入服务方法的控制器、题目必须属于当前会话、两次更新不会创建多条逻辑记录；当两个状态均为 false 时删除记录。

  测试类的最小 fixture 为：

  ```java
  import com.jiakao.ydt.mapper.BizQuestionActionMapper;
  import static org.mockito.ArgumentMatchers.anyBoolean;
  import static org.mockito.Mockito.*;

  private QuestionQueryService questionQueryService;
  private BizMockExamMapper mockExamMapper;
  private BizWrongBookMapper wrongBookMapper;
  private SysCoachMapper coachMapper;
  private SysStudentMapper studentMapper;
  private BizMockExamSessionMapper sessionMapper;
  private BizQuestionActionMapper actionMapper;
  private MockExamService service;
  private BizMockExamSession session;

  @BeforeEach
  void setUp() {
      questionQueryService = mock(QuestionQueryService.class);
      mockExamMapper = mock(BizMockExamMapper.class);
      wrongBookMapper = mock(BizWrongBookMapper.class);
      coachMapper = mock(SysCoachMapper.class);
      studentMapper = mock(SysStudentMapper.class);
      sessionMapper = mock(BizMockExamSessionMapper.class);
      actionMapper = mock(BizQuestionActionMapper.class);
      service = new MockExamService(questionQueryService, mockExamMapper, wrongBookMapper,
              coachMapper, studentMapper, sessionMapper, new ObjectMapper(), actionMapper);
  }
  ```

  `MockExamService` 的新增 `BizQuestionActionMapper` 构造参数放在现有 `ObjectMapper` 参数之后；迁移任务只更新本测试的构造调用，不改动无关测试。

  ```java
  @Test
  void actionUpdateKeepsFavoriteAndMarkedIndependent() {
      session = activeSession("token", 501L, List.of(1L, 2L));
      when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);

      MockQuestionActionRequest request = actionRequest("token", 1L, true, false);
      when(actionMapper.upsertState(any(), any(), anyBoolean(), anyBoolean(), any())).thenReturn(1);
      var first = service.updateAction(501L, request);
      assertThat(first).extracting("questionId", "favorite", "marked").containsExactly(1L, true, false);

      request.setFavorite(false);
      request.setMarked(true);
      var second = service.updateAction(501L, request);
      assertThat(second).extracting("questionId", "favorite", "marked").containsExactly(1L, false, true);
      verify(actionMapper, times(2)).upsertState(any(), any(), anyBoolean(), anyBoolean(), any());
  }

  @Test
  void clearingBothFlagsDeletesTheActionRow() {
      session = activeSession("token", 501L, List.of(1L, 2L));
      when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
      MockQuestionActionRequest request = actionRequest("token", 1L, false, false);
      when(actionMapper.delete(any(LambdaQueryWrapper.class))).thenReturn(1);

      var result = service.updateAction(501L, request);

      assertThat(result).extracting("questionId", "favorite", "marked").containsExactly(1L, false, false);
      verify(actionMapper).delete(any(LambdaQueryWrapper.class));
      verify(actionMapper, never()).upsertState(any(), any(), anyBoolean(), anyBoolean(), any());
  }

  @Test
  void actionForQuestionOutsideSessionIsRejected() {
      session = activeSession("token", 501L, List.of(1L, 2L));
      when(sessionMapper.selectOne(any(LambdaQueryWrapper.class))).thenReturn(session);
      assertThatThrownBy(() -> service.updateAction(501L, actionRequest("token", 999L, true, false)))
          .isInstanceOf(BusinessException.class).hasMessageContaining("题目不属于当前考试");
      verifyNoInteractions(actionMapper);
  }
  ```

- [x] **Step 2: 运行动作测试确认失败**

  Run: `cd springboot; .\mvnw.cmd -Dtest=MockExamActionTest test`

  Expected: FAIL because the action DTO, mapper, entity, service method and test fixture do not exist.

- [x] **Step 3: 创建迁移和实体/mapper**

  `V20260901__question_actions.sql` 使用 MySQL：

  ```sql
  CREATE TABLE IF NOT EXISTS biz_question_action (
      id BIGINT NOT NULL AUTO_INCREMENT,
      user_id BIGINT NOT NULL,
      question_id BIGINT NOT NULL,
      favorite TINYINT NOT NULL DEFAULT 0,
      marked TINYINT NOT NULL DEFAULT 0,
      create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
      update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
      PRIMARY KEY (id),
      UNIQUE KEY uk_user_question (user_id, question_id),
      KEY idx_question_action_user (user_id)
  ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学员题目收藏与标记';
  ```

  `R20260901__question_actions.sql` 使用 `DROP TABLE IF EXISTS biz_question_action;`。`BizQuestionAction` 映射布尔字段为 `Boolean`，`BizQuestionActionMapper` 继承 `BaseMapper<BizQuestionAction>`。

  在 `database/jiakao_yidiantong.sql` 的 `biz_mock_exam_session` 表结构之后同步加入同一张 `biz_question_action` 表结构，不插入动作种子数据；迁移文件和可导入数据库快照必须保持列名、默认值和唯一键一致。

  `QuestionActionMigrationTest` 导入 `java.nio.file.Files`、`java.nio.file.Path`，读取 `../database/migrations/V20260901__question_actions.sql` 和 `../database/jiakao_yidiantong.sql`，使用如下断言验证 schema 契约：

  ```java
  @Test
  void migrationAndDumpContainTheSameActionSchema() throws Exception {
      String migration = Files.readString(Path.of("../database/migrations/V20260901__question_actions.sql"));
      String dump = Files.readString(Path.of("../database/jiakao_yidiantong.sql"));
      assertThat(migration).contains("UNIQUE KEY uk_user_question (user_id, question_id)")
              .contains("favorite TINYINT NOT NULL DEFAULT 0")
              .contains("marked TINYINT NOT NULL DEFAULT 0");
      assertThat(dump).contains("CREATE TABLE `biz_question_action`")
              .contains("UNIQUE INDEX `uk_user_question`");
  }
  ```

- [x] **Step 4: 实现动作更新服务和 start 状态装配**

  在 `MockExamService` 注入 `BizQuestionActionMapper`，同步更新 `MockExamSessionTest` 的构造参数。实现 `updateAction(Long userId, MockQuestionActionRequest req)`：

  1. `requireSession` 校验 token、用户、subject、ACTIVE 和过期；
  2. 解析快照并拒绝不在快照中的 questionId；
  3. 控制器使用 `@PreAuthorize("hasRole('STUDENT')")` 限制调用者；服务对 null userId 直接拒绝，避免公开接口或内部误调用写入记录；
  4. 两个状态均为 false 时按 `(userId, questionId)` 删除；至少一个状态为 true 时调用 mapper 的单条 `INSERT ... ON DUPLICATE KEY UPDATE`，原子写入两个状态，避免并发点击产生重复逻辑记录；
  5. 返回规范化的 `MockQuestionActionVO`。

  `MockStartResponse` 增加 `Map<Long, MockQuestionActionVO> actions`，构造器保持已有三参数调用兼容（增加四参数构造器或显式 setter）。`start(...)` 接收 userId 后，学员批量查询当前快照 questionIds，转成按 questionId 的 map；游客返回 `Map.of()`。不得向游客写动作记录。显式保留如下三参数构造器，避免已有调用点因 Lombok 字段增加而失效：

  ```java
  public MockStartResponse(String sessionId, LocalDateTime expiresAt, List<QuestionExamVO> questions) {
      this.sessionId = sessionId;
      this.expiresAt = expiresAt;
      this.questions = questions;
      this.actions = Map.of();
  }
  ```

  DTO 形状固定为：

  ```java
  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public class MockQuestionActionRequest {
      @NotBlank(message = "考试会话不能为空")
      private String sessionId;
      @NotNull(message = "科目不能为空")
      private Integer subject;
      @NotNull(message = "题目不能为空")
      private Long questionId;
      private boolean favorite;
      private boolean marked;
  }

  @Data
  @NoArgsConstructor
  @AllArgsConstructor
  public class MockQuestionActionVO {
      private Long questionId;
      private boolean favorite;
      private boolean marked;
  }
  ```

  上述 request 和 VO 分别保存为各自的 Java 文件，不能放在同一个 public class 文件中；request 的布尔字段按 primitive `boolean` 绑定缺省值 false，数据库实体字段使用 `Boolean` 以保留读取结果。

- [x] **Step 5: 补充 start 批量动作查询，避免 N+1**

  在 mapper 增加两个明确方法：批量读取使用 default 方法和 `LambdaQueryWrapper` 的 `eq(userId)` + `in(questionId)`，空集合直接返回 `List.of()`；状态写入使用带 `ON DUPLICATE KEY UPDATE` 的 `@Insert`。测试验证学员 start 只调用一次批量查询且 actions 的 key 是题目 ID，重复写入只保留一个唯一键记录。

  ```java
  default List<BizQuestionAction> selectByUserAndQuestionIds(Long userId, Collection<Long> questionIds) {
      if (userId == null || questionIds == null || questionIds.isEmpty()) return List.of();
      return selectList(new LambdaQueryWrapper<BizQuestionAction>()
              .eq(BizQuestionAction::getUserId, userId)
              .in(BizQuestionAction::getQuestionId, questionIds));
  }

  @Insert("""
          INSERT INTO biz_question_action
              (user_id, question_id, favorite, marked, create_time, update_time)
          VALUES (#{userId}, #{questionId}, #{favorite}, #{marked}, #{now}, #{now})
          ON DUPLICATE KEY UPDATE
              favorite = VALUES(favorite), marked = VALUES(marked), update_time = VALUES(update_time)
          """)
  int upsertState(@Param("userId") Long userId, @Param("questionId") Long questionId,
                  @Param("favorite") boolean favorite, @Param("marked") boolean marked,
                  @Param("now") LocalDateTime now);
  ```

- [x] **Step 6: 添加动作控制器接口**

  控制器添加：

  ```java
  @PutMapping("/actions")
  @PreAuthorize("hasRole('STUDENT')")
  public R<MockQuestionActionVO> updateAction(@Valid @RequestBody MockQuestionActionRequest req) {
      return R.ok(mockExamService.updateAction(SecurityUtils.requireUser().getId(), req));
  }
  ```

  动作 API 只暴露学员调用；游客不携带动作请求。即时判题 API 和动作 API 的 Axios 封装在任务 4 与 composable 一起加入，避免同一个 API 文件在两个提交中重复变更。

- [x] **Step 7: 运行后端和迁移静态测试**

  ```powershell
  cd springboot
  .\mvnw.cmd -Dtest=MockExamSessionTest,MockExamActionTest,MockQuestionActionControllerTest,QuestionActionMigrationTest test
  cd ..
  rg -n "uk_user_question|favorite TINYINT|marked TINYINT|CREATE TABLE" database/migrations/V20260901__question_actions.sql
  ```

  Expected：Maven tests PASS；迁移包含唯一键、两个默认 0 的状态列和用户索引。

- [x] **Step 8: 提交收藏标记契约**

  ```powershell
  git add database/migrations/V20260901__question_actions.sql database/migrations/R20260901__question_actions.sql database/jiakao_yidiantong.sql springboot/src/main/java/com/jiakao/ydt/entity/BizQuestionAction.java springboot/src/main/java/com/jiakao/ydt/mapper/BizQuestionActionMapper.java springboot/src/main/java/com/jiakao/ydt/dto/MockQuestionActionRequest.java springboot/src/main/java/com/jiakao/ydt/dto/MockQuestionActionVO.java springboot/src/main/java/com/jiakao/ydt/dto/MockStartResponse.java springboot/src/main/java/com/jiakao/ydt/service/MockExamService.java springboot/src/main/java/com/jiakao/ydt/controller/MockExamController.java springboot/src/test/java/com/jiakao/ydt/service/MockExamActionTest.java springboot/src/test/java/com/jiakao/ydt/controller/MockQuestionActionControllerTest.java springboot/src/test/java/com/jiakao/ydt/database/QuestionActionMigrationTest.java
  git diff --cached --check
  git commit -m "feat: persist student question actions"
  ```

---

## 4. 先实现考试状态 composable 和游客本地动作存储

**Files:**
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/features/mock/questionActions.js`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/features/mock/questionActions.test.js`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/features/mock/useMockExamSession.js`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/features/mock/useMockExamSession.test.js`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/api/biz.js`

- [x] **Step 1: 先写游客动作存储失败测试**

  `questionActions.test.js` 使用 Vitest 的 jsdom `localStorage`，锁定版本化 key、坏 JSON 清空、favorite/marked 独立切换、localStorage 异常不阻塞考试：

  ```js
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
  import { createGuestActions, GUEST_ACTIONS_KEY } from './questionActions'

  beforeEach(() => localStorage.clear())
  afterEach(() => vi.restoreAllMocks())

  it('reads and writes versioned guest actions', () => {
    const actions = createGuestActions()
    expect(GUEST_ACTIONS_KEY).toBe('ydt_question_actions_v1')
    expect(actions.get(12)).toEqual({ favorite: false, marked: false })
    actions.set(12, { favorite: true, marked: false })
    expect(createGuestActions().get(12)).toEqual({ favorite: true, marked: false })
  })

  it('clears corrupted JSON and continues with empty state', () => {
    localStorage.setItem(GUEST_ACTIONS_KEY, '{broken')
    const actions = createGuestActions()
    expect(actions.get(12)).toEqual({ favorite: false, marked: false })
    expect(localStorage.getItem(GUEST_ACTIONS_KEY)).toBeNull()
  })

  it('keeps the answer flow usable when storage throws', () => {
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('quota') })
    expect(() => createGuestActions().set(12, { favorite: true, marked: true })).not.toThrow()
  })
  ```

- [x] **Step 2: 运行游客动作测试确认失败**

  Run: `cd vue; npm test -- --run src/features/mock/questionActions.test.js`

  Expected: FAIL because the action store does not exist.

- [x] **Step 3: 实现游客动作存储**

  `questionActions.js` 使用 `ydt_question_actions_v1`，存储结构为 `{ [questionId]: { favorite: boolean, marked: boolean } }`；读取时只接受对象、只保留合法布尔值，解析错误或存储异常返回空对象并尝试清除。提供 `get(questionId)`、`set(questionId, next)`、`toggle(questionId, field)`、`snapshot()`。`useMockExamSession` 通过 `start.actions` 初始化学员状态，通过 `mockQuestionAction` 保存后端状态，不把学员动作写入 localStorage。

  ```js
  export const GUEST_ACTIONS_KEY = 'ydt_question_actions_v1'

  const emptyAction = () => ({ favorite: false, marked: false })

  export function createGuestActions(storage = window.localStorage) {
    let state = read(storage)
    const persist = () => {
      try { storage.setItem(GUEST_ACTIONS_KEY, JSON.stringify(state)) } catch { /* keep exam usable */ }
    }
    const get = (id) => ({ ...emptyAction(), ...(state[String(id)] || {}) })
    const set = (id, next) => {
      const value = { favorite: Boolean(next?.favorite), marked: Boolean(next?.marked) }
      if (!value.favorite && !value.marked) delete state[String(id)]
      else state[String(id)] = value
      persist()
      return value
    }
    return {
      get,
      set,
      toggle(id, field) { const current = get(id); return set(id, { ...current, [field]: !current[field] }) },
      snapshot() { return JSON.parse(JSON.stringify(state)) },
    }
  }

  function read(storage) {
    try {
      const parsed = JSON.parse(storage.getItem(GUEST_ACTIONS_KEY) || '{}')
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error('invalid actions')
      return Object.fromEntries(Object.entries(parsed).flatMap(([id, value]) => {
        if (!value || typeof value !== 'object') return []
        return [[String(id), { favorite: Boolean(value.favorite), marked: Boolean(value.marked) }]]
      }))
    } catch {
      try { storage.removeItem(GUEST_ACTIONS_KEY) } catch { /* storage is optional */ }
      return {}
    }
  }
  ```

  在同一步更新 `vue/src/api/biz.js`，新增以下稳定封装，所有返回值继续由现有 `request.js` 解包 `body.data`：

  ```js
  export const mockPublicCheck = (data) => request.post('/mock-exams/public/check', data)
  export const mockCheck = (data) => request.post('/mock-exams/check', data)
  export const mockQuestionAction = (data) => request.put('/mock-exams/actions', data)
  ```

- [x] **Step 4: 写考试状态失败测试**

  `useMockExamSession.test.js` mock `mockPublicStart`、`mockPublicCheck`、`mockPublicSubmit`、`mockQuestionAction`，通过 composable 的公开方法验证状态，不依赖 DOM：

  ```js
  import { beforeEach, describe, expect, it, vi } from 'vitest'
  import { useMockExamSession } from './useMockExamSession'

  const question = (id, qType = 1) => ({ id, qType, title: `题目${id}`, optionA: '选项 A', optionB: '选项 B' })

  it('moves setup to active, confirms practice feedback, and requires reconfirm after answer change', async () => {
    const check = vi.fn().mockResolvedValue({ questionId: 1, userAnswer: 'A', correct: true, correctAnswer: 'A', analysis: '解析' })
    const session = useMockExamSession({ guest: true, subject: 1, api: { start: vi.fn().mockResolvedValue({ sessionId: 's1', expiresAt: null, questions: [question(1), question(2)], actions: {} }), check, submit: vi.fn() } })
    await session.start({ mode: 'RANDOM', questionCount: 2 })
    expect(session.state.phase).toBe('ACTIVE')
    session.selectAnswer('A')
    await session.confirmAnswer()
    expect(check).toHaveBeenCalledWith(expect.objectContaining({ sessionId: 's1', questionId: 1, userAnswer: 'A' }))
    expect(session.state.feedbackByQuestion[1].correct).toBe(true)
    session.retryCurrent()
    session.selectAnswer('B')
    expect(session.state.confirmed[1]).toBe(false)
  })

  it('does not call check for simulation and starts the 45-minute clock', async () => {
    const check = vi.fn()
    const session = useMockExamSession({ guest: true, subject: 4, api: { start: vi.fn().mockResolvedValue({ sessionId: 's2', expiresAt: null, questions: [question(1)], actions: {} }), check, submit: vi.fn().mockResolvedValue({ score: 100 }) } })
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    await session.confirmAnswer()
    expect(check).not.toHaveBeenCalled()
    expect(session.state.remainingSec).toBe(45 * 60)
  })

  it('submits all questions and enters result after the final interaction', async () => {
    const submit = vi.fn().mockResolvedValue({ score: 90, totalCount: 2, correctCount: 2, details: [] })
    const session = useMockExamSession({ guest: true, subject: 1, api: { start: vi.fn().mockResolvedValue({ sessionId: 's3', questions: [question(1), question(2)], actions: {} }), check: vi.fn(), submit } })
    await session.start({ mode: 'RANDOM', questionCount: 2 })
    session.selectAnswer('A'); await session.confirmAnswer(); await session.next()
    session.selectAnswer('A'); await session.confirmAnswer(); await session.next()
    expect(submit).toHaveBeenCalledOnce()
    expect(session.state.phase).toBe('RESULT')
  })
  ```

- [x] **Step 5: 运行考试状态测试确认失败**

  Run: `cd vue; npm test -- --run src/features/mock/useMockExamSession.test.js`

  Expected: FAIL because `useMockExamSession.js` does not exist.

- [x] **Step 6: 实现 `useMockExamSession` 状态机**

  提供 `state`、`start(config)`、`selectAnswer(value)`、`saveCurrent()`、`confirmAnswer()`、`retryCurrent()`、`previous()`、`next()`、`jumpTo(index)`、`toggleFavorite()`、`toggleMarked()`、`submit()`、`abandon()`、`openResultDetail(index)`；内部状态至少包含：

  ```js
  phase: 'SETUP' | 'ACTIVE' | 'RESULT'
  sessionId: ''
  subject: 1 | 4
  mode: 'RANDOM' | 'SEQUENTIAL' | 'SIMULATION'
  startedMode: 'RANDOM' | 'SEQUENTIAL' | 'SIMULATION'
  questions: []
  currentIndex: 0
  answers: {}
  confirmed: {}
  feedbackByQuestion: {}
  favoriteByQuestion: {}
  markedByQuestion: {}
  remainingSec: 0
  result: null
  submitting: false
  checking: false
  error: null
  ```

  规则实现细节：

  - `selectAnswer` 根据 `qType` 将数组排序拼接；答案改变时把当前题 `confirmed[id] = false` 并清掉旧 feedback。
  - `confirmAnswer` 没有答案直接返回 false 并设置可读错误；simulation 直接将题目标记为已答，不调用 check；其他模式调用 public/student check，失败时保留答案和当前题。`retryCurrent()` 清掉当前题的 feedback 和 confirmed 状态，使学员明确进入重新作答。
  - `next()` 先保存当前答案；最后一题如果练习题未确认则不提交，确认后提交所有题目，未答题由 `submit()` 抛出可显示错误；simulation 交卷前由 UI 确认未答数量。
  - `start()` 读取 `response.actions`；游客用 `createGuestActions` 初始化，学员将响应 map 复制进状态。
  - `toggleFavorite/Marked` 对游客先本地写入；学员先乐观更新，再调用 `mockQuestionAction`，失败时恢复快照并设置错误。
  - 计时器仅在 `startedMode === 'SIMULATION'` 时启动，每秒减 1，降到 0 清理计时器并调用 `submit({ byTimeout: true })`；`onBeforeUnmount` 和 `abandon` 都清理定时器。
  - `abandon()` 只清理内存考试状态，不清理动作存储。

- [x] **Step 7: 运行前端状态测试**

  ```powershell
  cd vue
  npm test -- --run src/features/mock/questionActions.test.js src/features/mock/useMockExamSession.test.js
  ```

  Expected: PASS；确认模拟模式没有调用 check，练习模式更改答案后必须再次确认。

- [x] **Step 8: 提交考试状态层**

  ```powershell
  git add vue/src/features/mock/questionActions.js vue/src/features/mock/questionActions.test.js vue/src/features/mock/useMockExamSession.js vue/src/features/mock/useMockExamSession.test.js vue/src/api/biz.js
  git diff --cached --check
  git commit -m "feat: add mock exam session state machine"
  ```

---

## 5. 拆分考试 setup、题目、答题卡、反馈和结果组件

**Files:**
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/mock/MockExamSetup.vue`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/mock/ExamWorkspace.vue`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/mock/ExamQuestion.vue`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/mock/ExamAnswerSheet.vue`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/mock/ExamFeedback.vue`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/mock/ExamResult.vue`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/mock/ExamAnswerSheet.test.js`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/mock/ExamFeedback.test.js`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/mock/ExamResult.test.js`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/MockExamPanel.vue`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/views/mock/MockExam.vue`

- [x] **Step 1: 先写答题卡失败测试**

  ```js
  import { mount } from '@vue/test-utils'
  import { describe, expect, it } from 'vitest'
  import ExamAnswerSheet from './ExamAnswerSheet.vue'

  const factory = (overrides = {}) => mount(ExamAnswerSheet, {
    props: {
      questions: [{ id: 1 }, { id: 2 }, { id: 3 }],
      currentIndex: 1,
      answers: { 1: 'A', 2: 'B' },
      confirmed: { 1: true },
      feedbackByQuestion: { 1: { correct: true } },
      markedByQuestion: { 2: true },
      ...overrides,
    },
  })

  it('exposes semantic status labels for current, answered, feedback and marked questions', () => {
    const buttons = factory().findAll('[data-question-index]')
    expect(buttons[0].attributes('aria-label')).toContain('第1题')
    expect(buttons[0].attributes('aria-label')).toContain('已反馈')
    expect(buttons[1].attributes('aria-label')).toContain('当前')
    expect(buttons[1].attributes('aria-label')).toContain('已作答')
    expect(buttons[1].attributes('aria-label')).toContain('已标记')
    expect(buttons[2].attributes('aria-label')).toContain('未作答')
  })

  it('emits jump when a question number is selected', async () => {
    const wrapper = factory()
    await wrapper.get('[data-question-index="2"]').trigger('click')
    expect(wrapper.emitted('jump')).toEqual([[2]])
  })
  ```

- [x] **Step 2: 运行答题卡测试确认失败**

  Run: `cd vue; npm test -- --run src/components/mock/ExamAnswerSheet.test.js`

  Expected: FAIL because the component does not exist.

- [x] **Step 3: 实现答题卡组件**

  `ExamAnswerSheet.vue` 使用明确的 `button`，每个题号的 `aria-label` 组合“第 N 题 + 当前/已作答/未作答 + 已反馈/已标记”；不只用颜色；提供 `jump`、`close` emits。桌面端固定右侧宽度 248px，移动端由父组件通过 `el-drawer` 承载。

- [x] **Step 4: 先写反馈失败测试**

  ```js
  import { mount } from '@vue/test-utils'
  import { describe, expect, it } from 'vitest'
  import ExamFeedback from './ExamFeedback.vue'

  it('renders correct feedback and analysis', () => {
    const wrapper = mount(ExamFeedback, { props: { feedback: { correct: true, correctAnswer: 'A', analysis: '解析内容' } } })
    expect(wrapper.text()).toContain('回答正确')
    expect(wrapper.text()).toContain('正确答案：A')
    expect(wrapper.text()).toContain('解析内容')
  })

  it('renders a stable empty analysis message', () => {
    const wrapper = mount(ExamFeedback, { props: { feedback: { correct: false, correctAnswer: 'B', analysis: '' } } })
    expect(wrapper.text()).toContain('暂无解析')
  })
  ```

- [x] **Step 5: 运行反馈测试确认失败**

  Run: `cd vue; npm test -- --run src/components/mock/ExamFeedback.test.js`

  Expected: FAIL because `ExamFeedback.vue` does not exist.

- [x] **Step 6: 实现考试展示组件**

  - `MockExamSetup.vue`：科目、随机/顺序/实战、题量、起始题号，emit `start`。
  - `ExamQuestion.vue`：根据 `qType` 显示单选、判断、多选，提供 `update-answer`；图片固定容器并有 alt；反馈锁定时禁用选项；收藏/标记按钮提供文字与 tooltip。
  - `ExamWorkspace.vue`：顶部科目/模式/进度/倒计时/放弃，左侧题目，右侧答题卡，底部上一题/确认答案/下一题/交卷；手机端通过 `el-drawer` 打开答题卡，`Escape` 关闭抽屉；操作按钮有键盘 focus；使用 `aria-live` 宣布反馈和倒计时临界状态。
  - `ExamFeedback.vue`：正确/错误、用户答案、正确答案、解析、章节；缺解析显示“暂无解析”；提供 `retry` emit。
  - `ExamResult.vue`：显示得分、及格、正确数、用时；支持“全部 / 错题 / 标记题”筛选，逐题显示 title、答案、解析，旧 details 缺字段显示 `—` / “暂无解析”。
  - `MockExamPanel.vue`：保留 `guest`、`subject` props，改为创建 composable、在 `SETUP/ACTIVE/RESULT` 渲染对应组件，并保留外部使用路径；不再在自身保存答案、计时器或接口判定。

- [x] **Step 7: 先写逐题结果筛选测试并实现筛选**

  ```js
  import { mount } from '@vue/test-utils'
  import { describe, expect, it } from 'vitest'
  import ExamResult from './ExamResult.vue'

  it('filters all, wrong and marked details without exposing missing analysis as undefined', async () => {
    const wrapper = mount(ExamResult, {
      props: {
        result: { score: 80, passed: false, correctCount: 1, totalCount: 2, durationSec: 20, details: [
          { questionId: 1, title: '正确题', correct: true, analysis: '' },
          { questionId: 2, title: '错误题', correct: false, correctAnswer: 'B', analysis: '解析' },
        ] },
        markedIds: [2],
      },
    })
    expect(wrapper.text()).toContain('正确题')
    expect(wrapper.text()).toContain('错误题')
    expect(wrapper.text()).toContain('暂无解析')
    await wrapper.get('[data-filter="wrong"]').trigger('click')
    expect(wrapper.text()).not.toContain('正确题')
    await wrapper.get('[data-filter="marked"]').trigger('click')
    expect(wrapper.text()).toContain('错误题')
  })
  ```

  运行：`cd vue; npm test -- --run src/components/mock/ExamResult.test.js`；预期在组件实现前 FAIL。随后让 `ExamResult.vue` 通过 `data-filter="all|wrong|marked"` 按 `result.details` 和 `markedIds` 筛选，并将空解析显示为“暂无解析”。

- [x] **Step 8: 运行考试组件测试和构建**

  ```powershell
  cd vue
  npm test -- --run src/components/mock/ExamAnswerSheet.test.js src/components/mock/ExamFeedback.test.js src/components/mock/ExamResult.test.js
  npm run build
  ```

  Expected: tests PASS，Vite build PASS；无模板编译错误和未解析的别名。

- [x] **Step 9: 提交考试展示层**

  ```powershell
  git add vue/src/components/mock vue/src/components/MockExamPanel.vue vue/src/views/mock/MockExam.vue
  git diff --cached --check
  git commit -m "feat: build focused mock exam workspace"
  ```

---

## 6. 拆分首页区块并实现游客/学员身份化首页

**Files:**
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/home/HomeHero.vue`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/home/LearningFlowSection.vue`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/home/ExamHub.vue`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/home/HomeAiSection.vue`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/home/SchoolDiscoverySection.vue`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/home/EnrollmentSection.vue`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/home/HomeHero.test.js`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/home/EnrollmentSection.test.js`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/views/HomePage.test.js`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/views/HomePage.vue`

- [x] **Step 1: 先写首页身份分支失败测试**

  `HomeHero.test.js` 使用纯 props 验证游客不出现私有指标，学员显示学习阶段/错题/最近成绩/报名状态；`EnrollmentSection.test.js` 验证游客、未报名学员、已报名可评价学员和已评价学员四种文案分支；`HomePage.test.js` 验证一个公共榜单失败时页面仍保留主行动和其他 section。

  ```js
  import { mount } from '@vue/test-utils'
  import { describe, expect, it } from 'vitest'
  import HomeHero from './HomeHero.vue'
  import EnrollmentSection from './EnrollmentSection.vue'

  it('keeps guest hero public and action oriented', () => {
    const wrapper = mount(HomeHero, { props: { persona: { kind: 'GUEST', displayName: '游客', wrongCount: null, latestScore: null, enrolled: null }, stats: { schools: 12, coaches: 34, reviews: 56 } } })
    expect(wrapper.text()).toContain('开始科目一练习')
    expect(wrapper.text()).toContain('找驾校')
    expect(wrapper.text()).not.toContain('错题')
  })

  it('shows student progress and enrollment state', () => {
    const wrapper = mount(HomeHero, { props: { persona: { kind: 'STUDENT', displayName: '小林', learningStage: 2, wrongCount: 7, latestScore: 92, enrollmentLabel: '安心驾校 · 李教练', enrolled: true }, stats: { schools: 12, coaches: 34, reviews: 56 } } })
    expect(wrapper.text()).toContain('科目二阶段')
    expect(wrapper.text()).toContain('7')
    expect(wrapper.text()).toContain('92')
    expect(wrapper.text()).toContain('安心驾校')
  })

  it('renders visitor enrollment CTA and student review state', () => {
    const guest = mount(EnrollmentSection, { props: { persona: { kind: 'GUEST' }, schools: [] } })
    expect(guest.text()).toContain('注册保存学习记录')
    const reviewable = mount(EnrollmentSection, { props: { persona: { kind: 'STUDENT' }, enrollment: { enrolled: true, canSubmitReview: true }, schools: [] } })
    expect(reviewable.text()).toContain('评价驾校与教练')
  })
  ```

  `vue/src/views/HomePage.test.js` 单独使用 mock API 和游客 store，测试公共榜单失败不会让页面失去主行动：

  ```js
  import { mount } from '@vue/test-utils'
  import { beforeEach, describe, expect, it, vi } from 'vitest'

  const api = vi.hoisted(() => ({
    schoolsPublic: vi.fn(),
    schoolsPublicRankings: vi.fn(),
    coachesPublicRankings: vi.fn(),
    reviewsPublicRecent: vi.fn(),
  }))

  vi.mock('@/api/biz', () => api)
  vi.mock('@/stores/user', () => ({
    useUserStore: () => ({
      token: '', user: null, isStudent: false, isAdmin: false, isSchool: false, isCoach: false,
      loadProfile: vi.fn(), clearAuth: vi.fn(),
    }),
  }))

  describe('HomePage failure isolation', () => {
    beforeEach(() => {
      api.schoolsPublic.mockResolvedValue([{ id: 1, name: '安心驾校' }])
      api.schoolsPublicRankings.mockRejectedValue(new Error('offline'))
      api.coachesPublicRankings.mockResolvedValue([])
      api.reviewsPublicRecent.mockResolvedValue([])
    })

    it('keeps the primary action and other sections when a ranking request fails', async () => {
      const { default: HomePage } = await import('./HomePage.vue')
      const wrapper = mount(HomePage, { global: { stubs: { RouterLink: true } } })
      await new Promise((resolve) => setTimeout(resolve, 0))
      expect(wrapper.text()).toContain('开始科目一练习')
      expect(wrapper.text()).toContain('AI 学车助手')
      expect(wrapper.text()).toContain('加载失败')
      expect(wrapper.text()).toContain('重试')
    })
  })
  ```

- [x] **Step 2: 运行首页测试确认失败**

  Run: `cd vue; npm test -- --run src/components/home/HomeHero.test.js src/components/home/EnrollmentSection.test.js src/views/HomePage.test.js`

  Expected: FAIL because the extracted components do not exist.

- [x] **Step 3: 实现 HomeHero 和流程区块**

  `HomeHero.vue`：

  - 左侧品牌 eyebrow、标题、说明、主按钮 `start-practice`、次按钮 `find-school`、游客辅助注册/AI入口；学员主按钮根据 `wrongCount > 0` 显示“巩固 7 道错题”，否则显示“开始科目一练习”。
  - 右侧使用本地 `home-hero.jpg`，`loading="eager"`、`alt="学员在教练陪同下进行车内驾驶练习"`、固定 `aspect-ratio`，图片失败显示深蓝 fallback 文案。
  - 学员状态显示学习阶段、错题数量、最近成绩、报名状态；游客只显示公共驾校/教练/评价数量。
  - emits `start-practice`、`find-school`、`open-workspace`。

  `LearningFlowSection.vue`：四阶段横向轨道，学员高亮当前 `learningStage`，游客高亮第一阶段并标注“了解流程”；手机端横向滚动；点击阶段 emit `toggle-stage`，使用 `aria-expanded`。

- [x] **Step 4: 实现考试入口和 AI 容器**

  `ExamHub.vue` 用两个入口卡片展示科目一“100 题 / 45 分钟实战模拟”和科目四“50 题 / 45 分钟实战模拟”，练习入口打开配置；实战入口打开全屏/固定定位专注容器；不在首页直接渲染题目区。对非学员登录角色显示公开练习提示并传 `guest: true`。

  `HomeAiSection.vue` 只负责 section 标题、角色 badge、描述、快捷问题，内部复用 `AiChatPanel.vue` 并将 props 原样传递；不复制聊天状态。

- [x] **Step 5: 实现驾校/教练榜单、评价和局部错误状态**

  `SchoolDiscoverySection.vue` 接收 `schoolRank`、`coachRank`、`reviews`、loading/error 状态和 `openSchool`；桌面展示前 3 名和“查看完整榜单”操作，完整榜单可展开分页；每个子列表独立 loading/empty/error/retry；详情弹窗展示学校地址、电话、邮箱、工作时间、C1/C2价格和教练团队。评价摘要保留学员标签、驾校/教练、评分、时间和内容（若接口没有内容则显示“暂无文字评价”）。

- [x] **Step 6: 实现报名/评价区块**

  `EnrollmentSection.vue` 始终渲染 `id="enroll"`：

  - 游客：报名价值说明、登录/注册按钮、找驾校按钮；不请求学员私有接口。
  - 学员未报名：学校、教练、手机、邮箱表单；`studentEnroll` 成功后更新 store/profile 和 enrollment。
  - 已报名：显示学校、教练、时间、联系方式；可评价显示两个 1–5 星并调用 `studentReview`；已评价显示完成提示。
  - 其他角色：公共报名说明，不展示学员私有字段。

  表单提交前校验学校、教练、手机号、邮箱；学校切换清空教练并处理加载/错误；所有事件由父页面传入或通过现有 API 调用，局部失败不让首页白屏。

- [x] **Step 7: 重写 HomePage 为页面编排器**

  `HomePage.vue` 保留 `useUserStore`、`useRoute`、`useRouter`，只维护：

  - token/profile 恢复；游客/学员/其他角色 persona；
  - `schoolsPublic`、`schoolsPublicRankings`、`coachesPublicRankings`、`reviewsPublicRecent` 的独立加载状态、错误和重试；
  - 学员确认后并行请求 `studentEnrollment`、`wrongBookPage({ current: 1, size: 1 })`、`mockRecords({ current: 1, size: 1 })`，用 `Promise.allSettled`，不阻塞首屏行动；
  - section 锚点滚动、详情弹窗 state、报名/评价回调；
  - 顶部桌面导航：首页、学车流程、模拟考试、AI 助手、驾校榜单、我的报名；移动端横向滚动导航；登录/注册/驾校入驻/工作台/退出。

  页面模板按 `hero → flow → exam → ai → schools → enroll → footer` 编排；删除旧的 inline `el-collapse` 流程、旧考试双卡片、旧表格/报名 markup 和首页自身答题状态；不删除 `AiChatPanel` 功能。

  `HomePage.test.js` 使用 `vi.mock('@/api/biz', ...)` 为 `schoolsPublic()`、`schoolsPublicRankings()`、`coachesPublicRankings()`、`reviewsPublicRecent()` 返回可控 Promise，并 mock `useUserStore()` 为游客；测试必须断言 `schoolsPublicRankings()` reject 后仍渲染 hero、AI 和学校区块的失败重试入口。组件测试挂载 `HomePage.vue` 时同时 stub `MockExamPanel`、`AiChatPanel`、`el-button`、`el-dropdown`、`el-dropdown-menu`、`el-dropdown-item`、`el-dialog`、`el-skeleton`、`el-empty`、`el-alert`、`el-table`、`el-pagination` 和 `el-rate`，避免把 Element Plus 运行时细节混入页面错误隔离断言。

- [x] **Step 8: 添加页面局部错误隔离并适配 reduced motion**

  首屏 skeleton 只覆盖公共统计和学校区块的非关键内容；主按钮在榜单失败时仍可用。IntersectionObserver 入场动画和数字递增遵守 `prefers-reduced-motion: reduce`；所有按钮有 focus-visible；图片加载错误保留可读 fallback。

- [x] **Step 9: 运行首页单测与构建**

  ```powershell
  cd vue
  npm test -- --run src/features/home/homeData.test.js src/components/home/HomeHero.test.js src/components/home/EnrollmentSection.test.js src/views/HomePage.test.js
  npm run build
  ```

  Expected: tests PASS，build PASS；页面不再从 `HomePage.vue` 直接管理考试答案、计时器和判题。

- [x] **Step 10: 提交首页组件化变更**

  ```powershell
  git add vue/src/components/home vue/src/features/home vue/src/views/HomePage.vue
  git diff --cached --check
  git commit -m "feat: rebuild homepage as learner task center"
  ```

---

## 7. 接入专注考试容器、响应式细节和端到端验收

**Files:**
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/playwright.config.js`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/package.json`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/package-lock.json`
- Create: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/e2e/home-exam.spec.js`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/home/ExamHub.vue`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/MockExamPanel.vue`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/mock/ExamWorkspace.vue`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/mock/ExamAnswerSheet.vue`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/components/mock/ExamResult.vue`
- Modify: `C:/Users/ASUS/IdeaProjects/DrivingTest/vue/src/views/mock/MockExam.vue`

- [x] **Step 1: 先写浏览器验收脚本**

  创建 `vue/e2e/home-exam.spec.js`，使用 Playwright 的 `page.route()` 返回固定数据，避免浏览器验收依赖外部数据库。页面契约固定为：HomePage 的“开始科目一练习”打开名为“科目一练习”的考试对话框；对话框内 setup 主按钮名为“开始练习”；科目卡实战按钮名为“科目一实战模拟”；选项使用 `data-answer="A"` 等属性；交卷确认按钮名为“确认交卷”。

  ```js
  import { expect, test } from '@playwright/test'

  async function mockGuestHome(page) {
    await page.route('**/api/schools/public/list', route => route.fulfill({
      json: { code: 0, data: [{ id: 1, name: '安心驾校' }] },
    }))
    await page.route('**/api/schools/public/rankings', route => route.fulfill({
      json: { code: 0, data: [{ id: 1, name: '安心驾校', ratingAvg: 4.8, ratingCount: 28 }] },
    }))
    await page.route('**/api/coaches/public/rankings', route => route.fulfill({
      json: { code: 0, data: [{ coachName: '李教练', schoolName: '安心驾校', ratingAvg: 4.9, ratingCount: 16 }] },
    }))
    await page.route('**/api/reviews/public/recent**', route => route.fulfill({
      json: { code: 0, data: [] },
    }))
    await page.route('**/api/mock-exams/public/start', async route => {
      const body = route.request().postDataJSON()
      const simulation = body.mode === 'SIMULATION'
      await route.fulfill({
        json: {
          code: 0,
          data: {
            sessionId: simulation ? 'simulation-session' : 'practice-session',
            expiresAt: null,
            questions: [{
              id: 1,
              qType: 1,
              title: simulation ? '实战题：车辆靠边停车前应当怎么做？' : '车辆靠边停车前应当怎么做？',
              optionA: '观察后视镜',
              optionB: '直接停车',
            }],
            actions: {},
          },
        },
      })
    })
    await page.route('**/api/mock-exams/public/check', route => route.fulfill({
      json: {
        code: 0,
        data: {
          questionId: 1,
          userAnswer: 'A',
          correct: true,
          correctAnswer: 'A',
          analysis: '先观察后视镜，确认安全后再靠边停车。',
          chapter: '安全驾驶',
        },
      },
    }))
    await page.route('**/api/mock-exams/public/submit', route => route.fulfill({
      json: {
        code: 0,
        data: {
          id: null,
          subject: 1,
          score: 100,
          totalCount: 1,
          correctCount: 1,
          durationSec: 12,
          passed: true,
          details: [{
            questionId: 1,
            userAnswer: 'A',
            correctAnswer: 'A',
            correct: true,
            title: '实战题：车辆靠边停车前应当怎么做？',
            analysis: '先观察后视镜，确认安全后再靠边停车。',
            chapter: '安全驾驶',
          }],
        },
      },
    }))
  }

  test('guest can start practice and see answer feedback', async ({ page }) => {
    await mockGuestHome(page)
    await page.goto('/')
    await page.getByRole('button', { name: '开始科目一练习' }).click()
    const dialog = page.getByRole('dialog', { name: '科目一练习' })
    await dialog.getByRole('button', { name: '开始练习' }).click()
    await dialog.locator('[data-answer="A"]').click()
    await page.getByRole('button', { name: '确认答案' }).click()
    await expect(page.getByText('回答正确')).toBeVisible()
    await expect(page.getByText('先观察后视镜，确认安全后再靠边停车。')).toBeVisible()
  })

  test('simulation does not expose answer before submit', async ({ page }) => {
    await mockGuestHome(page)
    await page.goto('/')
    await page.getByRole('button', { name: '科目一实战模拟' }).click()
    const dialog = page.getByRole('dialog', { name: '科目一实战模拟' })
    await dialog.getByRole('button', { name: '开始实战模拟' }).click()
    await dialog.locator('[data-answer="A"]').click()
    await expect(dialog).not.toContainText('正确答案')
    await expect(dialog).not.toContainText('回答正确')
    await dialog.getByRole('button', { name: '交卷' }).click()
    await dialog.getByRole('button', { name: '确认交卷' }).click()
    await expect(page.getByText('逐题结果')).toBeVisible()
    await expect(page.getByText('正确答案：A')).toBeVisible()
  })
  ```

- [x] **Step 2: 配置并运行浏览器测试确认初始失败**

  在 `vue/package.json` 增加 `@playwright/test` 开发依赖和 `"test:e2e": "playwright test"`，在 `vue/playwright.config.js` 写入：

  ```js
  import { defineConfig } from '@playwright/test'

  export default defineConfig({
    testDir: './e2e',
    timeout: 30_000,
    use: {
      baseURL: 'http://127.0.0.1:5173',
      headless: true,
      trace: 'retain-on-failure',
    },
    webServer: {
      command: 'npm run dev -- --host 127.0.0.1',
      url: 'http://127.0.0.1:5173',
      reuseExistingServer: true,
      timeout: 120_000,
    },
  })
  ```

  从 `vue` 目录安装并先运行：

  ```powershell
  npm install -D @playwright/test@1.52.0
  npx playwright install chromium
  npm run test:e2e -- e2e/home-exam.spec.js
  ```

  Expected: FAIL until the new buttons, selectors and routed exam workspace are implemented.

- [x] **Step 3: 实现全屏/专注考试容器**

  `ExamHub.vue` 的 `start-exam(subject, mode)` 打开 fixed overlay（`role="dialog"`, `aria-modal="true"`），将背景页面设为不可交互；HomePage 的 `start-practice` 事件打开“科目一练习” setup，科目卡的实战事件打开“科目一实战模拟” setup。`MockExamPanel` 接收 `focus-mode` 和 `start-config`，在 setup 时隐藏不必要导航；关闭/放弃时恢复 body overflow 和焦点。保留 `/app/mock-exam` 页面使用同一组件。

- [x] **Step 4: 完成桌面、平板、手机响应式规则**

  - 1440px：`.exam-workspace` 两栏 grid，题目区 `minmax(0, 1fr)`，答题卡 248px；顶部固定不遮挡正文。
  - 900px：缩小间距和侧栏宽度，答题卡仍可点击；首页榜单转为可读卡片或水平滚动。
  - 640px：隐藏桌面答题卡，用 `el-drawer` 从右侧打开；底部操作栏 `position: sticky` 并留出安全区；hero 双栏变单栏；导航横向滚动；无 `100vw` 造成的横向溢出。
  - `@media (prefers-reduced-motion: reduce)`：关闭 reveal、数字递增、按钮/卡片非必要 transition 和计时器脉冲。

  `ExamQuestion.vue` 的每个选项控件必须输出 `data-answer="A"`、`data-answer="B"` 等属性，并以 `aria-pressed` 或等价文字状态表达选中状态，保证浏览器测试和键盘用户共享同一交互入口。

- [x] **Step 5: 完善失败、确认和可访问性状态**

  - 首页各榜单显示 `加载中 / 暂无数据 / 加载失败 + 重试`，学校详情失败显示可关闭错误；报名接口失败保留表单值。
  - 题目 start 失败显示“重新开始”，check 失败保留当前答案并显示“重试”；交卷前存在未答题先弹出未答数量确认；session 过期/重复交卷转到可重新开始状态。
  - `aria-live="polite"` 宣布“回答正确/回答错误”“剩余 5 分钟”“交卷完成”；答题卡 `aria-label` 携带文字状态；Esc 关闭移动端抽屉；键盘可完成选项和确认/前后题。

- [x] **Step 6: 运行全量验证**

  ```powershell
  Set-Location 'C:/Users/ASUS/IdeaProjects/DrivingTest/vue'
  npm test
  npm run build
  npm run test:e2e -- e2e/home-exam.spec.js
  Set-Location 'C:/Users/ASUS/IdeaProjects/DrivingTest/springboot'
  .\mvnw.cmd test
  Set-Location 'C:/Users/ASUS/IdeaProjects/DrivingTest'
  ```

  Expected: Vue 全量测试 PASS、Vite build PASS、Maven 全量测试 PASS、Playwright 两个核心场景 PASS。若本机未启动前后端，先分别启动 `cd vue; npm run dev` 与 `cd springboot; .\mvnw.cmd spring-boot:run`，再运行浏览器测试；不得用跳过测试代替验收。

- [x] **Step 7: 做多视口和源码静态验收**

  使用 Playwright 对 1440×900、900×900、390×844 截图并检查，保存到 `vue/test-results/home-exam/<viewport>.png`：

  ```js
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(await page.evaluate(() => window.innerWidth))
  ```

  同时运行：

  ```powershell
  rg -n "answer|analysis" vue/src/components/mock vue/src/features/mock
  rg -n 'loading="eager"|aria-live|prefers-reduced-motion|ydt_question_actions_v1' vue/src
  ```

  预期：答案/解析只在 check/结果数据流中出现，不进入 start 题目展示；关键可访问性和动作存储实现存在。

- [x] **Step 8: 提交联调和验收**

  ```powershell
  git add vue/playwright.config.js vue/package.json vue/package-lock.json vue/e2e/home-exam.spec.js vue/src/components/home/ExamHub.vue vue/src/components/MockExamPanel.vue vue/src/components/mock/ExamWorkspace.vue vue/src/components/mock/ExamAnswerSheet.vue vue/src/components/mock/ExamResult.vue vue/src/views/mock/MockExam.vue
  git diff --cached --check
  git commit -m "test: verify responsive homepage and exam flows"
  ```

---

## 8. 完成前自检清单

- [x] **Step 1: 对照 spec 做覆盖检查**

  逐项确认 `docs/superpowers/specs/2026-09-01-homepage-exam-refactor-design.md` 的目标、身份分支、四阶段流程、科目一/四入口、AI、榜单/评价、报名、视觉 tokens、本地 hero、即时判题安全约束、交卷 details、收藏/标记、错误处理、可访问性、响应式和范围外限制，都能在任务 1–7 找到对应文件和测试。

- [x] **Step 2: 扫描计划占位符**

  ```powershell
  $planPath = 'docs/superpowers/plans/2026-09-01-homepage-exam-refactor.md'
  $patterns = @('T' + 'BD', 'TO' + 'DO', '适当' + '处理', '类似' + ' Task', '待' + '补', '以' + '后')
  $planText = Get-Content -Raw $planPath
  $patterns | Where-Object { $planText.Contains($_) }
  ```

  预期：无输出；计划中的浏览器测试、素材来源和所有接口字段都已给出具体契约，没有未决占位内容。

- [x] **Step 3: 做类型/命名一致性检查**

  ```powershell
  rg -n "useMockExamSession|MockAnswerCheck|MockQuestionAction|MockExamDetail|actions|feedbackByQuestion|favoriteByQuestion|markedByQuestion" docs/superpowers/plans/2026-09-01-homepage-exam-refactor.md
  ```

  预期：request/VO/service/controller/API/composable/组件中使用相同字段名；`subject`、`sessionId`、`questionId`、`userAnswer`、`correctAnswer`、`analysis`、`chapter` 不出现大小写漂移。

- [x] **Step 4: 保存计划并检查 Markdown**

  ```powershell
  git diff --check -- docs/superpowers/plans/2026-09-01-homepage-exam-refactor.md
  ```

  预期：无空白错误；计划路径固定为 `docs/superpowers/plans/2026-09-01-homepage-exam-refactor.md`。

---

## 9. 运行可靠性与全量验收（续执行）

> 本节记录首页/工作台重构完成后的运行可靠性收尾，目标是 Redis 不可用、单个接口失败、地图 SDK/第三方服务异常时仍保持页面可用，并完成用户指定的全量验证。

- [x] **Step 1: 完成 P0 配置与 P1/P2 交互缺口**

  覆盖 Redis 可选缓存降级、首次工作台加载不卡顿、Dashboard 局部错误/重试、报名考场请求失败隔离、重复提交保护，以及预约/培训/招生/教练学员/考场页面的加载失败状态与重试入口。

  已完成：Redis 缓存降级、Dashboard 局部错误隔离、科目三报名/考场地图/线路/地理编码/路径规划错误态与重试，以及跨页面异步请求失效、重复提交和卸载清理保护。

- [x] **Step 2: 增强 Dashboard 与 Redis 回源测试**

  补齐 ECharts 成功初始化、重试成功、组件卸载期间异步请求完成不初始化图表；增加 Spring Cache 拦截器在 Redis 读取失败时回源业务方法的集成级测试，并确保缓存故障日志不输出完整业务 key。

  已完成并由后端全量测试覆盖：Redis 读取失败回源、Dashboard 图表生命周期和重试行为；缓存故障日志仅输出脱敏标识。

- [x] **Step 3: 完成考场地图与线路异常隔离**

  考场列表、线路展开、路线规划、地图 SDK、地理编码失败时显示局部错误与重试，不产生未捕获 Promise；地图弹窗关闭或组件卸载期间不再初始化实例。

  已完成：地图/路线地图对象在构造异常、弹窗关闭和组件卸载时统一释放；路线删除先核验本地线路、成功立即更新本地状态、失败可重试；质量复审结论为 `QUALITY_APPROVED`。

- [x] **Step 4: 执行前端全量测试、构建和两条首页考试 E2E**

  运行 Vitest 全量、Vite 构建、首页/考试 Playwright E2E，并记录通过数与失败原因。

  验收证据（2026-09-06）：`npm test -- --maxWorkers=1 --minWorkers=1` 为 `47 files / 426 tests passed`；`npm run build` 成功；`npm run test:e2e -- e2e/home-exam.spec.js e2e/live-workspace.spec.js` 为 `6 passed`，无失败。

- [x] **Step 5: 执行四角色工作台与多视口验收**

  ADMIN、SCHOOL、COACH、STUDENT 分别执行登录、工作台首屏、考场地图、核心业务页冒烟；完成 1440×900、900×900、390×844 截图和横向溢出检查。

  验收证据：四角色工作台 E2E 均通过；三视口 `document.documentElement.scrollWidth === window.innerWidth`，无横向溢出。截图保存于 `vue/test-results/home-exam/home-1440x900.png`、`home-900x900.png`、`home-390x844.png`。

- [x] **Step 6: 执行后端全量测试与静态检查**

  运行 Maven 全量测试、后端编译/静态检查、前端构建产物检查，并核对真实接口返回结构和错误日志。

  验收证据（2026-09-06）：`mvn test` 为 `345 tests / 0 failures / 0 errors`，`BUILD SUCCESS`；`git diff --check` 通过；前端构建产物生成成功；静态扫描未发现考试模拟题面提前暴露答案的问题。

- [x] **Step 7: 更新最终验收记录与待完善清单**

  仅将有新鲜命令证据的事项勾选为完成；记录已知但不影响用户体验的低优先级待完善项，保存 Markdown 检查结果。

  最终验收时间：2026-09-06 21:05（系统时区 UTC+08:00）。本轮无阻塞缺陷。

  低优先级待完善清单（不影响当前用户体验）：

  - Sass legacy JS API 弃用警告，待升级相关构建链路。
  - Vite CJS Node API 弃用警告，待迁移 Vite 配置调用方式。
  - 生产包存在大于 500 kB 的 chunk，后续可继续做路由级 `manualChunks`/动态导入拆分。
  - 测试桩存在 Element Plus 表格列的 extraneous attributes 警告，仅影响测试输出。

---

## Execution Handoff

Plan complete and saved to `docs/superpowers/plans/2026-09-01-homepage-exam-refactor.md`. Two execution options:

1. **Subagent-Driven (recommended)** - dispatch a fresh subagent per task, review between tasks, fast iteration.
2. **Inline Execution** - execute tasks in this session using executing-plans, batch execution with checkpoints for review.

Which approach?
