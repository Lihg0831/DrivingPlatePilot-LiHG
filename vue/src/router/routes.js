export const appChildRoutes = [
  // 1. 概览与智能
  { path: 'dashboard', name: 'Dashboard', component: () => import('@/views/Dashboard.vue'), meta: { title: '数据看板', roles: ['ADMIN', 'SCHOOL'], group: '概览与智能', icon: 'LayoutDashboard' } },
  { path: 'my-driving', name: 'MyDriving', component: () => import('@/views/student/StudentDriving.vue'), meta: { title: '我的学车', roles: ['STUDENT'], group: '概览与智能', icon: 'CarFront' } },
  { path: 'my-students', name: 'CoachStudents', component: () => import('@/views/teaching/CoachStudents.vue'), meta: { title: '我的学员', roles: ['COACH'], group: '概览与智能', icon: 'Users' } },
  { path: 'intelligent-assistant', name: 'RoleAgentWorkspace', component: () => import('@/views/ai/RoleAgentWorkspacePage.vue'), meta: { title: '智能助手', roles: ['ADMIN', 'SCHOOL', 'COACH'], group: '概览与智能', icon: 'Sparkles' } },
  { path: 'messages', name: 'Messages', component: () => import('@/views/chat/MessagesPage.vue'), meta: { title: '消息中心', roles: ['ADMIN', 'SCHOOL', 'COACH', 'STUDENT'], group: '概览与智能', icon: 'MessageSquare' } },
  // 2. 教学与招生
  { path: 'enrollments', name: 'Enrollments', component: () => import('@/views/enrollment/EnrollmentList.vue'), meta: { title: '招生管理', roles: ['ADMIN', 'SCHOOL'], group: '教学与招生', icon: 'UserPlus' } },
  { path: 'billing', name: 'BillingCenter', component: () => import('@/views/billing/BillingCenter.vue'), meta: { title: '班型与学费', roles: ['ADMIN', 'SCHOOL', 'STUDENT'], group: '教学与招生', icon: 'Receipt' } },
  { path: 'appointments', name: 'Appointments', component: () => import('@/views/teaching/AppointmentList.vue'), meta: { title: '练车预约', roles: ['ADMIN', 'SCHOOL', 'COACH', 'STUDENT'], group: '教学与招生', icon: 'CalendarClock' } },
  { path: 'trainings', name: 'Trainings', component: () => import('@/views/teaching/TrainingList.vue'), meta: { title: '培训签到', roles: ['ADMIN', 'SCHOOL', 'COACH', 'STUDENT'], group: '教学与招生', icon: 'ClipboardCheck' } },
  { path: 'teaching-ops', name: 'TeachingOps', component: () => import('@/views/teaching/TeachingOps.vue'), meta: { title: '排班与车队', roles: ['ADMIN', 'SCHOOL', 'COACH'], group: '教学与招生', icon: 'Wrench' } },
  // 3. 考试与题库
  { path: 'venues', name: 'Venues', component: () => import('@/views/exam/VenueList.vue'), meta: { title: '考场与线路', roles: ['ADMIN', 'SCHOOL', 'COACH', 'STUDENT'], group: '考试与题库', icon: 'MapPinned' } },
  { path: 'exam-reg', name: 'ExamReg', component: () => import('@/views/exam/ExamRegistration.vue'), meta: { title: '考场报考', roles: ['ADMIN', 'SCHOOL', 'COACH', 'STUDENT'], group: '考试与题库', icon: 'FileCheck2' } },
  { path: 'mock-exam', name: 'MockExam', component: () => import('@/views/mock/MockExam.vue'), meta: { title: '模拟考试', roles: ['STUDENT'], group: '考试与题库', icon: 'GraduationCap' } },
  { path: 'subject2-sim', name: 'Subject2Sim', component: () => import('@/views/exam/Subject2SimulatorPage.vue'), meta: { title: '科二点位模拟', roles: ['STUDENT', 'COACH', 'SCHOOL', 'ADMIN'], group: '考试与题库', icon: 'Compass' } },
  { path: 'mock-records', name: 'MockRecords', component: () => import('@/views/mock/MockRecords.vue'), meta: { title: '考试记录', roles: ['STUDENT', 'COACH'], group: '考试与题库', icon: 'History' } },
  { path: 'wrong-book', name: 'WrongBook', component: () => import('@/views/mock/WrongBook.vue'), meta: { title: '错题本', roles: ['STUDENT'], group: '考试与题库', icon: 'BookX' } },
  // 4. 平台与治理
  { path: 'schools', name: 'Schools', component: () => import('@/views/admin/SchoolList.vue'), meta: { title: '驾校管理', roles: ['ADMIN'], group: '平台与治理', icon: 'Building2' } },
  { path: 'users', name: 'Users', component: () => import('@/views/admin/UserList.vue'), meta: { title: '账号管理', roles: ['ADMIN', 'SCHOOL'], group: '平台与治理', icon: 'UserCog' } },
  { path: 'questions', name: 'Questions', component: () => import('@/views/admin/QuestionList.vue'), meta: { title: '题库管理', roles: ['ADMIN'], group: '平台与治理', icon: 'Database' } },
  { path: 'knowledge-base', name: 'KnowledgeBase', component: () => import('@/views/admin/KnowledgeBase.vue'), meta: { title: 'AI知识库', roles: ['ADMIN'], group: '平台与治理', icon: 'BookOpenCheck' } },
  { path: 'agent-model-settings', name: 'AgentModelSettings', component: () => import('@/views/admin/AgentModelSettings.vue'), meta: { title: 'Agent 模型配置', roles: ['ADMIN'], group: '平台与治理', icon: 'SlidersHorizontal' } },
  { path: 'ai-finops', name: 'AiFinopsAndEval', component: () => import('@/views/admin/AiFinopsAndEvalPage.vue'), meta: { title: 'AI 成本与评测', roles: ['ADMIN'], group: '平台与治理', icon: 'Coins' } },
  { path: 'reports', name: 'Reports', component: () => import('@/views/report/ReportExport.vue'), meta: { title: '报表导出', roles: ['ADMIN', 'SCHOOL'], group: '平台与治理', icon: 'FileSpreadsheet' } },
  { path: 'audit-logs', name: 'AuditAndModeration', component: () => import('@/views/admin/AuditAndModeration.vue'), meta: { title: '审计与风控', roles: ['ADMIN', 'SCHOOL'], group: '平台与治理', icon: 'ShieldCheck' } },
]

export const routes = [
  { path: '/', name: 'Home', component: () => import('@/views/HomePage.vue'), meta: { public: true } },
  { path: '/login', name: 'Login', component: () => import('@/views/Login.vue'), meta: { public: true } },
  { path: '/register', name: 'Register', component: () => import('@/views/Register.vue'), meta: { public: true } },
  {
    path: '/register/coach',
    name: 'RegisterCoach',
    component: () => import('@/views/RegisterCoach.vue'),
    meta: { public: true },
  },
  {
    path: '/register/school',
    name: 'RegisterSchool',
    component: () => import('@/views/RegisterSchool.vue'),
    meta: { public: true },
  },
  {
    path: '/app',
    component: () => import('@/layout/MainLayout.vue'),
    redirect: '/app/dashboard',
    children: appChildRoutes,
  },
  { path: '/mock-cashier', name: 'MockCashier', component: () => import('@/views/billing/MockCashier.vue'), meta: { public: true } },
  { path: '/subject2-sim', name: 'PublicSubject2Sim', component: () => import('@/views/exam/Subject2SimulatorPage.vue'), meta: { public: true } },
  { path: '/legal/privacy', name: 'LegalPrivacy', component: () => import('@/views/legal/LegalDocumentPage.vue'), meta: { public: true } },
  { path: '/legal/terms', name: 'LegalTerms', component: () => import('@/views/legal/LegalDocumentPage.vue'), meta: { public: true } },
  { path: '/:pathMatch(.*)*', name: 'NotFound', component: () => import('@/views/NotFound.vue'), meta: { public: true } },
]

export default routes
