import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { DOMWrapper, enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { nextTick, reactive } from 'vue'

import DashboardStatusBarChart from '@/components/workspace/DashboardStatusBarChart.vue'
import SchoolDiscoverySection from '@/components/home/SchoolDiscoverySection.vue'
import SchoolDetailDialog from '@/components/home/SchoolDetailDialog.vue'
import AiChatPanel from '@/components/ai/AiChatPanel.vue'
import ExamRegistration, { resetOfficialInfoCache } from '@/views/exam/ExamRegistration.vue'
import VenueList from '@/views/exam/VenueList.vue'
import { useAgentRunSession } from '@/features/agent/useAgentRunSession'

const aiApi = vi.hoisted(() => ({
  aiChat: vi.fn(),
  aiChatStream: vi.fn(),
  aiInitialSuggestions: vi.fn(),
  createAiConversation: vi.fn(),
  aiConversations: vi.fn(),
  aiConversationMessages: vi.fn(),
  deleteAiConversation: vi.fn(),
  drivingAgentAdviceAsync: vi.fn(),
  roleAgentAnalysisAsync: vi.fn(),
  aiAgentRun: vi.fn(),
  aiRecentAgentRun: vi.fn(),
  streamAgentRunEvents: vi.fn(),
}))

const bizApi = vi.hoisted(() => ({
  examRegPage: vi.fn(),
  examRegCreate: vi.fn(),
  examRegReadiness: vi.fn(),
  examRegOfficialBooking: vi.fn(),
  examRegStatus: vi.fn(),
  officialExamScheduleInfo: vi.fn(),
  reportExportExamRegs: vi.fn(),
  venuesPage: vi.fn(),
  venueRoutes: vi.fn(),
  venueCreate: vi.fn(),
  venueUpdate: vi.fn(),
  routeCreate: vi.fn(),
  routeUpdate: vi.fn(),
  routeDelete: vi.fn(),
  routePlannedPath: vi.fn(),
  venueGeocode: vi.fn(),
}))

const copilotApi = vi.hoisted(() => ({
  venueRouteTips: vi.fn(),
}))

const externalNotifyApi = vi.hoisted(() => ({
  downloadExamRegistrationIcs: vi.fn(),
}))

const guestStorage = vi.hoisted(() => ({
  loadGuestChat: vi.fn(),
  saveGuestChat: vi.fn(),
  clearGuestChat: vi.fn(),
}))

const amap = vi.hoisted(() => ({
  loadAmapScript: vi.fn(),
}))

const download = vi.hoisted(() => ({
  downloadBlob: vi.fn(),
}))

const mockMessage = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
}))

const mockMessageBox = vi.hoisted(() => ({
  confirm: vi.fn(),
}))

const mockUserStore = reactive({
  token: '',
  user: null,
  isCoach: false,
  isStudent: true,
  isAdmin: false,
  isSchool: false,
})

vi.mock('@/api/ai', () => aiApi)
vi.mock('@/api/biz', () => bizApi)
vi.mock('@/api/copilot', () => copilotApi)
vi.mock('@/api/externalNotify', () => externalNotifyApi)
vi.mock('@/features/ai/guestChatStorage', () => guestStorage)
vi.mock('@/utils/amapLoader', () => amap)
vi.mock('@/utils/download', () => download)
vi.mock('@/router', () => ({ default: { push: vi.fn() } }))
vi.mock('@/stores/user', () => ({ useUserStore: () => mockUserStore }))
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: mockMessage,
  ElMessageBox: mockMessageBox,
}))

afterEach(() => {
  vi.clearAllMocks()
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

function collectFilesRecursive(dir) {
  if (!existsSync(dir)) return []
  const results = []
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const fullPath = join(dir, entry.name)
    if (entry.isDirectory()) {
      results.push(...collectFilesRecursive(fullPath))
    } else if (entry.isFile()) {
      results.push(fullPath)
    }
  }
  return results
}

function assertNoInvalidSvgNumbers(wrapper) {
  const svg = wrapper.get('[data-testid="status-bar-svg"]')
  const attrsToCheck = ['d', 'x', 'y', 'width', 'height', 'x1', 'x2', 'y1', 'y2', 'transform', 'viewBox']
  const nodes = [svg.element, ...svg.element.querySelectorAll('*')]
  for (const node of nodes) {
    for (const attr of attrsToCheck) {
      const val = node.getAttribute(attr)
      if (val !== null) {
        expect(val, `${node.tagName} ${attr}="${val}"`).not.toMatch(/NaN|Infinity/i)
      }
    }
  }
}

describe('Pkg6 Gate 2 Empirical Challenger Probes', () => {
  describe('DashboardStatusBarChart SVG edge-case probes', () => {
    it('handles zero, negative, null, undefined, NaN, Infinity, and huge values without NaN or Infinity in SVG attributes', async () => {
      const wrapper = mount(DashboardStatusBarChart, {
        props: {
          categories: ['待审核', '异常值', '超大值', '空值'],
          series: [
            { name: '招生', color: '#2563eb', data: [0, -42, null, undefined] },
            { name: '预约', color: '#059669', data: [Number.NaN, Number.POSITIVE_INFINITY, 1e12, -0.5] },
            { name: '报考', color: '#d97706', data: [Number.MAX_SAFE_INTEGER, Number.NEGATIVE_INFINITY, 0, 'not-a-num'] },
          ],
          isDark: false,
        },
      })

      await nextTick()
      assertNoInvalidSvgNumbers(wrapper)

      const firstBar = wrapper.get('[data-testid="status-bar-rect-0-0"]')
      expect(firstBar.attributes('d')).toBe('')
    })

    it('handles mismatched series lengths vs categories (shorter, longer, null data, empty series/categories)', async () => {
      const wrapper = mount(DashboardStatusBarChart, {
        props: {
          categories: ['A', 'B', 'C', 'D'],
          series: [
            { name: '短序列', data: [5] },
            { name: '长序列', data: [1, 2, 3, 4, 5, 6, 7] },
            { name: '空序列', data: null },
            null,
          ],
        },
      })

      await nextTick()
      assertNoInvalidSvgNumbers(wrapper)
      expect(wrapper.findAll('[data-testid^="status-bar-group-"]')).toHaveLength(4)

      await wrapper.setProps({ categories: [], series: [{ name: '孤立序列', data: [10, 20] }] })
      await nextTick()
      assertNoInvalidSvgNumbers(wrapper)
      expect(wrapper.findAll('[data-testid^="status-bar-group-"]')).toHaveLength(0)

      await wrapper.setProps({ categories: ['A', 'B'], series: [] })
      await nextTick()
      assertNoInvalidSvgNumbers(wrapper)
      expect(wrapper.findAll('[data-testid^="status-bar-group-"]')).toHaveLength(0)
    })

    it('handles rapid isDark theme flips cleanly and updates bar and tooltip colors reactively', async () => {
      const wrapper = mount(DashboardStatusBarChart, {
        props: {
          categories: ['已通过', '待审核'],
          series: [{ name: '招生', data: [10, 4] }],
          isDark: false,
        },
      })

      await wrapper.get('[data-testid="status-bar-group-0"]').trigger('mouseenter')
      await nextTick()

      const lightFill = wrapper.get('[data-testid="status-bar-rect-0-0"]').attributes('fill')
      const lightTipStyle = wrapper.get('[data-testid="status-bar-tooltip"]').attributes('style')
      expect(wrapper.attributes('data-theme')).toBe('light')

      for (const dark of [true, false, true, false, true]) {
        await wrapper.setProps({ isDark: dark })
        await nextTick()
        expect(wrapper.attributes('data-theme')).toBe(dark ? 'dark' : 'light')
      }

      expect(wrapper.get('[data-testid="status-bar-rect-0-0"]').attributes('fill')).not.toBe(lightFill)
      expect(wrapper.get('[data-testid="status-bar-tooltip"]').attributes('style')).not.toBe(lightTipStyle)
      assertNoInvalidSvgNumbers(wrapper)
    })

    it('rotates X-axis labels for >6 categories and dismisses tooltip on keyboard Escape', async () => {
      const wrapper = mount(DashboardStatusBarChart, {
        props: {
          categories: ['S1', 'S2', 'S3', 'S4', 'S5', 'S6', 'S7'],
          series: [{ name: '数量', data: [3, 6, 9, 12, 5, 2, 8] }],
        },
      })

      await nextTick()
      assertNoInvalidSvgNumbers(wrapper)

      const xLabels = wrapper.findAll('[data-testid="status-bar-x-label"]')
      expect(xLabels).toHaveLength(7)
      for (const label of xLabels) {
        expect(label.attributes('transform')).toContain('rotate(-24')
        expect(label.attributes('font-size')).toBe('11')
      }

      const group2 = wrapper.get('[data-testid="status-bar-group-2"]')
      await group2.trigger('focus')
      await nextTick()
      expect(wrapper.find('[data-testid="status-bar-tooltip"]').exists()).toBe(true)
      expect(wrapper.get('[data-testid="status-bar-tooltip"]').text()).toContain('S3')

      await group2.trigger('keydown.escape')
      await nextTick()
      expect(wrapper.find('[data-testid="status-bar-tooltip"]').exists()).toBe(false)

      // empty=true must suppress tooltip even if focused
      await wrapper.setProps({ empty: true })
      await group2.trigger('focus')
      await nextTick()
      expect(wrapper.find('[data-testid="status-bar-tooltip"]').exists()).toBe(false)
    })
  })

  describe('Split SFC edge-case probes', () => {
    it('SchoolDiscoverySection: handles empty lists, opens SchoolDetailDialog with min(92vw, 680px), and has zero @/api/ imports', async () => {
      const sfcSource = readFileSync(resolve('src/components/home/SchoolDiscoverySection.vue'), 'utf8')
      expect(sfcSource).not.toContain('@/api/')

      const dialogStub = {
        template: '<div v-if="modelValue" role="dialog" :data-width="width" :data-append="String(appendToBody)"><slot /></div>',
        props: {
          modelValue: Boolean,
          width: String,
          appendToBody: Boolean,
          title: String,
        },
      }

      const emptyWrapper = mount(SchoolDiscoverySection, {
        props: {
          schoolRank: [],
          coachRank: [],
          reviews: [],
        },
        global: { stubs: { ElDialog: dialogStub } },
      })
      await nextTick()
      expect(emptyWrapper.find('[role="dialog"]').exists()).toBe(false)
      expect(emptyWrapper.find('[data-testid="reviews-carousel"]').exists()).toBe(false)

      const wrapper = mount(SchoolDiscoverySection, {
        props: {
          schoolRank: [{ id: 88, name: '先锋驾校', city: '武汉', ratingAvg: 4.9, ratingCount: 15 }],
          coachRank: [],
          reviews: [],
          detailVisible: false,
          schoolDetail: null,
        },
        global: { stubs: { ElDialog: dialogStub } },
      })

      await wrapper.get('.rank-panel li .detail-link').trigger('click')
      expect(wrapper.emitted('open-school')).toEqual([[88]])

      await wrapper.setProps({
        detailVisible: true,
        schoolDetail: { id: 88, name: '先锋驾校', city: '武汉', coaches: [] },
      })
      await nextTick()

      const detailComp = wrapper.findComponent(SchoolDetailDialog)
      expect(detailComp.exists()).toBe(true)
      expect(detailComp.props('dialogWidth')).toBe('min(92vw, 680px)')

      const dialog = wrapper.get('[role="dialog"]')
      expect(dialog.attributes('data-width')).toBe('min(92vw, 680px)')
      expect(dialog.attributes('data-append')).toBe('true')
      expect(dialog.text()).toContain('先锋驾校')
      expect(dialog.text()).toContain('暂无教练信息')
    })

    it('AiChatPanel: hides header when showHeader=false, supports retryLast() on partial stream, and neutralizes malformed markdown/code blocks', async () => {
      mockUserStore.token = ''
      mockUserStore.user = null
      guestStorage.loadGuestChat.mockReturnValue([])
      aiApi.aiInitialSuggestions.mockResolvedValue({ roleCode: 'GUEST', suggestions: [] })

      let attempt = 0
      aiApi.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
        attempt += 1
        if (attempt === 1) {
          onEvent({ event: 'delta', data: { content: '未闭合回答片段' } })
          onEvent({
            event: 'partial',
            data: {
              turnId: payload.turnId,
              reply: '未闭合回答片段',
              retryable: true,
            },
          })
          return {
            turnId: payload.turnId,
            reply: '未闭合回答片段',
            retryable: true,
          }
        }
        const maliciousMarkdown = [
          '# 安全标题',
          '',
          '<img src=x onerror=alert(2)>',
          '[恶意链接](javascript:alert(3))',
          '[![<script>bad</script>](javascript:alert(4))](https://safe.example.com/ok)',
          '<script>alert(5)</script',
          '',
          '```js',
          'const x = "<script>alert(1)</script>";',
          // deliberately unclosed code fence at EOF
        ].join('\n')
        onEvent({ event: 'delta', data: { content: maliciousMarkdown } })
        onEvent({
          event: 'complete',
          data: {
            turnId: payload.turnId,
            reply: maliciousMarkdown,
            sources: [],
          },
        })
        return {
          turnId: payload.turnId,
          reply: maliciousMarkdown,
          sources: [],
        }
      })

      const wrapper = mount(AiChatPanel, {
        props: {
          roleLabel: '游客',
          description: '隐藏头部测试',
          showHeader: false,
        },
        global: {
          directives: { loading: () => {} },
          stubs: {
            AiConversationList: { template: '<div />' },
            ElTag: { template: '<span><slot /></span>' },
            ElAlert: { template: '<div>{{ title }}</div>', props: ['title'] },
            ElEmpty: { template: '<div>{{ description }}</div>', props: ['description'] },
            ElDrawer: { template: '<div><slot /></div>', props: ['modelValue'] },
            ElButton: {
              template: '<button type="button" :disabled="disabled" @click="$emit(\'click\', $event)"><slot /></button>',
              props: ['disabled', 'loading', 'type', 'text', 'icon'],
              emits: ['click'],
            },
            ElInput: {
              template: '<textarea :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" @keydown="$emit(\'keydown\', $event)" />',
              props: ['modelValue', 'type', 'autosize', 'placeholder'],
              emits: ['update:modelValue', 'keydown'],
            },
          },
        },
      })
      await flushPromises()

      expect(wrapper.find('.ai-header').exists()).toBe(false)

      await wrapper.get('textarea').setValue('科二倒车入库')
      const sendBtn = wrapper.findAll('button').find((b) => b.text().includes('发送'))
      await sendBtn.trigger('click')
      await flushPromises()

      expect(aiApi.aiChatStream).toHaveBeenCalledTimes(1)
      const retryBtn = wrapper.findAll('button').find((b) => b.text().includes('重试本轮'))
      expect(retryBtn).toBeTruthy()

      await retryBtn.trigger('click')
      await flushPromises()

      expect(aiApi.aiChatStream).toHaveBeenCalledTimes(2)
      const firstCallTurnId = aiApi.aiChatStream.mock.calls[0][0].turnId
      const secondCallTurnId = aiApi.aiChatStream.mock.calls[1][0].turnId
      expect(secondCallTurnId).toBe(firstCallTurnId)

      const markdownHost = wrapper.findAll('.ai-text.ai-markdown').at(-1)
      expect(markdownHost.exists()).toBe(true)
      const html = markdownHost.html()
      expect(html).not.toMatch(/<script/i)
      expect(html).not.toMatch(/<img/i)
      expect(html).not.toMatch(/onerror=/i)
      expect(html).not.toMatch(/javascript:/i)
      expect(markdownHost.find('pre code').exists()).toBe(true)
      expect(markdownHost.find('a[href="https://safe.example.com/ok"]').exists()).toBe(true)
    })

    it('ExamRegistration: preserves defineExpose surface & resetOfficialInfoCache across split boundary', async () => {
      resetOfficialInfoCache()
      Object.assign(mockUserStore, {
        token: 'jwt',
        user: { id: 1, roleCode: 'STUDENT', learningStage: 2 },
        isCoach: false,
        isStudent: true,
        isAdmin: false,
        isSchool: false,
      })

      bizApi.examRegPage.mockResolvedValue({ records: [], total: 0 })
      bizApi.examRegReadiness.mockResolvedValue({
        examSubject: 'SUBJECT2',
        subjectLabel: '科目二',
        enrolled: true,
        readyToSubmit: true,
        checks: [],
        preparationChecklist: [],
      })
      bizApi.venuesPage.mockResolvedValue({ records: [{ id: 11, name: '南湖考场' }] })
      bizApi.officialExamScheduleInfo
        .mockResolvedValueOnce({
          title: '12123 首次公告',
          description: '第一次缓存',
          officialPageUrl: 'https://hb.122.gov.cn',
          remoteReachable: true,
        })
        .mockResolvedValueOnce({
          title: '12123 刷新公告',
          description: '重置缓存后重新加载',
          officialPageUrl: 'https://hb.122.gov.cn',
          remoteReachable: true,
        })

      const wrapper1 = mount(ExamRegistration, {
        attachTo: document.body,
        global: { stubs: { RoleAgentShortcut: true } },
      })
      await flushPromises()

      expect(bizApi.officialExamScheduleInfo).toHaveBeenCalledTimes(1)
      expect(wrapper1.vm.official.title).toBe('12123 首次公告')

      for (const key of [
        'load', 'loadOfficial', 'openOfficial', 'openDlg', 'onDlgClose',
        'loadVenues', 'retryVenues', 'save', 'setS', 'applyCoachFilter',
        'exportExamRegs', 'isTerminalStatus', 'table', 'displayRecords',
        'filteredRecords', 'query', 'loading', 'listError', 'infoLoading',
        'official', 'officialExpanded', 'dlg', 'form', 'venueOpts',
        'venueError', 'venuesLoading', 'venuesLoaded', 'saveLoading',
        'statusUpdating', 'coachFilter', 'lastRefreshAt', 'lastRefreshText',
      ]) {
        expect(wrapper1.vm[key], `ExamRegistration defineExpose missing "${key}"`).not.toBeUndefined()
      }

      await wrapper1.vm.openDlg({ examSubject: 'SUBJECT3', suggestedDate: '2027-02-01' })
      await flushPromises()
      expect(wrapper1.vm.dlg).toBe(true)
      expect(wrapper1.vm.form.examSubject).toBe('SUBJECT3')
      expect(wrapper1.vm.venueOpts).toEqual([{ id: 11, name: '南湖考场' }])
      wrapper1.vm.onDlgClose()
      expect(wrapper1.vm.venuesLoading).toBe(false)

      // Cache prevents duplicate official call before resetOfficialInfoCache
      await wrapper1.vm.loadOfficial()
      expect(bizApi.officialExamScheduleInfo).toHaveBeenCalledTimes(1)

      resetOfficialInfoCache()
      await wrapper1.vm.loadOfficial()
      expect(bizApi.officialExamScheduleInfo).toHaveBeenCalledTimes(2)
      expect(wrapper1.vm.official.title).toBe('12123 刷新公告')
    })

    it('VenueList: preserves defineExpose methods/state & coordinate/route helpers across split boundary', async () => {
      Object.assign(mockUserStore, {
        token: 'jwt',
        user: { id: 9, roleCode: 'ADMIN' },
        isCoach: false,
        isStudent: false,
        isAdmin: true,
        isSchool: false,
      })

      const venue = { id: 7, name: '东湖考场', address: '东湖路 7 号', longitude: 114.3, latitude: 30.5 }
      bizApi.venuesPage.mockResolvedValue({ records: [venue], total: 1 })
      bizApi.venueRoutes.mockResolvedValue([
        { id: 701, routeName: '1号线', routePathJson: '[[114.3,30.5],[114.31,30.51]]' },
      ])

      const wrapper = mount(VenueList, { attachTo: document.body })
      await flushPromises()

      for (const key of [
        'load', 'handleSearch', 'handleClearSearch', 'loadRoutes',
        'toggleVenueRoutes', 'setVenueExpanded', 'isVenueExpanded', 'onExpand',
        'openVenue', 'onVenueDlgClosed', 'fillCoordsFromAddress', 'saveVenue',
        'openRoute', 'onRouteDlgClosed', 'hasRoutePath', 'saveRoute', 'delRoute',
        'openMap', 'retryMap', 'cancelMap', 'destroyMap', 'openRouteMap',
        'retryRouteMap', 'cancelRouteMap', 'destroyRouteMap', 'table', 'query',
        'loading', 'pageError', 'expandedVenueIds', 'routesMap', 'routesLoading',
        'routesError', 'routeDeleting', 'vDlg', 'vForm', 'venueEditId',
        'venueSaving', 'venueFormError', 'geoLoading', 'geoError', 'rDlg', 'rForm',
        'routeSaving', 'routeFormError', 'mapDlg', 'mapTarget', 'mapHint',
        'mapError', 'routeMapDlg', 'routeMapRoute', 'routeMapHint', 'routeMapError',
        'routeTipsOpen', 'routeTipsTarget', 'routeTipsVenueName', 'lightingSimOpen',
        'openRouteTips',
      ]) {
        expect(wrapper.vm[key], `VenueList defineExpose missing "${key}"`).not.toBeUndefined()
      }

      expect(wrapper.vm.hasRoutePath({ routePathJson: '[[114.3,30.5],[114.31,30.51]]' })).toBe(true)
      expect(wrapper.vm.hasRoutePath({ routePathJson: 'invalid' })).toBe(false)

      await wrapper.vm.toggleVenueRoutes(venue)
      await flushPromises()
      expect(wrapper.vm.isVenueExpanded(7)).toBe(true)
      expect(wrapper.vm.routesMap[7]).toHaveLength(1)

      wrapper.vm.openVenue(venue)
      expect(wrapper.vm.vDlg).toBe(true)
      expect(wrapper.vm.venueEditId).toBe(7)
      wrapper.vm.onVenueDlgClosed()
      expect(wrapper.vm.venueEditId).toBeNull()

      wrapper.vm.destroyMap()
      wrapper.vm.destroyRouteMap()
      expect(wrapper.vm.mapError).toBe(false)
      expect(wrapper.vm.routeMapError).toBe(false)
    })
  })

  describe('useAgentRunSession & retired sync endpoint invariants', () => {
    it('contains zero retired sync endpoint strings (/ai/driving-agent/advice or /ai/role-agent/analyses without /async) in src/api or src/features/agent', () => {
      const targetDirs = [resolve('src/api'), resolve('src/features/agent')]
      const syncEndpointPattern = /\/ai\/driving-agent\/advice(?!\/async)|\/ai\/role-agent\/analyses(?!\/async)/

      for (const dir of targetDirs) {
        const files = collectFilesRecursive(dir).filter((file) => !/\.test\./.test(file))
        expect(files.length).toBeGreaterThan(0)
        for (const file of files) {
          const content = readFileSync(file, 'utf8')
          expect(content, `Retired sync endpoint found in ${file}`).not.toMatch(syncEndpointPattern)
        }
      }
    })

    it('useAgentRunSession only exposes async execution and rejects duplicate concurrent submits', async () => {
      let resolveSubmit
      aiApi.drivingAgentAdviceAsync.mockImplementation(
        () => new Promise((resolve) => { resolveSubmit = resolve }),
      )
      aiApi.aiAgentRun.mockResolvedValue({ id: 99, status: 'RUNNING' })

      const session = useAgentRunSession({
        agentType: 'STUDENT_DRIVING',
        streamEvents: null,
      })

      expect(session.submitSync).toBeUndefined()
      expect(typeof session.submitAsync).toBe('function')

      const firstPromise = session.submitAsync({ periodDays: 30 })
      expect(session.isActive.value).toBe(true)
      await expect(session.submitAsync({ periodDays: 30 })).rejects.toThrow('已有任务执行中')

      resolveSubmit({ runId: 99, status: 'RUNNING' })
      await firstPromise
      expect(session.activeRunId.value).toBe(99)
      session.stop()
    })
  })
})
