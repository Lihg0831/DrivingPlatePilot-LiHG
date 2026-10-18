import { flushPromises, mount } from '@vue/test-utils'
import { h, inject, provide, reactive, toRef } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import VenueList from './VenueList.vue'

const api = vi.hoisted(() => ({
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
const amap = vi.hoisted(() => ({ loadAmapScript: vi.fn() }))
const message = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn() }))
const store = reactive({ isAdmin: true })
const tableDataKey = Symbol('tableData')

vi.mock('@/api/biz', () => api)
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: message,
}))
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/utils/amapLoader', () => amap)
const stubs = {
  ElCard: { template: '<section><slot name="header" /><slot /></section>' },
  ElButton: {
    props: ['disabled', 'loading'],
    template: '<button :disabled="disabled" :data-loading="loading" @click="$emit(\'click\')"><slot /></button>',
  },
  ElInput: {
    props: ['modelValue', 'type'],
    emits: ['update:modelValue'],
    template: '<textarea v-if="type === \'textarea\'" :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" /><input v-else :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" />',
  },
  ElInputNumber: {
    props: ['modelValue'],
    emits: ['update:modelValue'],
    template: '<input :value="modelValue" @input="$emit(\'update:modelValue\', Number($event.target.value))" />',
  },
  ElTable: {
    props: ['data'],
    setup(props) {
      provide(tableDataKey, toRef(props, 'data'))
    },
    template: '<div data-testid="venue-table"><slot /></div>',
  },
  ElTableColumn: {
    setup(_, { slots }) {
      const data = inject(tableDataKey)
      return () => h('div', (data?.value || []).flatMap((row) => slots.default?.({ row }) || []))
    },
  },
  ElPagination: true,
  ElForm: { template: '<form><slot /></form>' },
  ElFormItem: { template: '<div><slot /></div>' },
  ElImage: true,
  ElDialog: {
    props: ['modelValue', 'title'],
    emits: ['update:modelValue', 'close', 'closed'],
    methods: {
      close() {
        this.$emit('close')
        this.$emit('update:modelValue', false)
        this.$emit('closed')
      },
    },
    template: '<div v-if="modelValue" role="dialog"><button v-if="title && title.includes(\'考场\')" data-testid="close-venue-dialog" @click="close">关闭</button><button v-if="title && title.includes(\'地图 ·\')" data-testid="close-venue-map-dialog" @click="close">关闭</button><slot /><slot name="footer" /></div>',
  },
}

const venue = {
  id: 7,
  name: '东城考场',
  address: '东城区考试路 7 号',
  longitude: 116.4,
  latitude: 39.9,
}

function mountPage() {
  return mount(VenueList, { global: { stubs } })
}

describe('VenueList async isolation', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.venuesPage.mockResolvedValue({ records: [venue], total: 1 })
    api.venueRoutes.mockResolvedValue([])
    api.venueCreate.mockResolvedValue({})
    api.venueUpdate.mockResolvedValue({})
    api.routeCreate.mockResolvedValue({})
    api.routeUpdate.mockResolvedValue({})
    api.routeDelete.mockResolvedValue({})
    api.routePlannedPath.mockResolvedValue({ path: [[116.4, 39.9], [116.41, 39.91]], planMode: 'DRIVING' })
    api.venueGeocode.mockResolvedValue({ longitude: 116.4, latitude: 39.9 })
    amap.loadAmapScript.mockResolvedValue({
      Map: vi.fn(() => ({ destroy: vi.fn() })),
      Marker: vi.fn(),
      Polyline: vi.fn(),
    })
  })

  it('keeps the page shell and exposes a retry when venues fail', async () => {
    api.venuesPage.mockRejectedValueOnce(new Error('考场服务暂时不可用'))
    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.text()).toContain('考场与线路')
    expect(wrapper.get('[data-testid="venue-table"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('考场服务暂时不可用')
    expect(wrapper.get('[data-testid="retry-venues"]').exists()).toBe(true)
    await expect(wrapper.vm.load()).resolves.toBeUndefined()
  })

  it('keeps a route expansion error local and retryable', async () => {
    api.venueRoutes.mockRejectedValueOnce(new Error('线路服务暂时不可用'))
    const wrapper = mountPage()
    await flushPromises()

    await expect(wrapper.vm.onExpand(venue, [venue])).resolves.toBeUndefined()
    await flushPromises()

    expect(wrapper.text()).toContain('线路服务暂时不可用')
    expect(wrapper.get('[data-testid="retry-routes-7"]').exists()).toBe(true)
  })

  it('shows a loading state for each venue while its routes request is pending', async () => {
    const routesRequest = deferred()
    api.venueRoutes.mockReturnValueOnce(routesRequest.promise)
    const wrapper = mountPage()
    await flushPromises()

    const pending = wrapper.vm.loadRoutes(venue.id)
    await wrapper.vm.$nextTick()

    expect(wrapper.vm.routesLoading[venue.id]).toBe(true)
    expect(wrapper.text()).toContain('线路加载中')

    routesRequest.resolve([])
    await pending

    expect(wrapper.vm.routesLoading[venue.id]).toBeUndefined()
  })

  it('does not let an expired route request clear the latest request loading state', async () => {
    const oldRequest = deferred()
    const latestRequest = deferred()
    api.venueRoutes.mockReturnValueOnce(oldRequest.promise).mockReturnValueOnce(latestRequest.promise)
    const wrapper = mountPage()
    await flushPromises()

    const oldLoad = wrapper.vm.loadRoutes(venue.id)
    const latestLoad = wrapper.vm.loadRoutes(venue.id)
    await wrapper.vm.$nextTick()
    expect(wrapper.vm.routesLoading[venue.id]).toBe(true)

    oldRequest.resolve([{ id: 1, routeName: '过期线路' }])
    await oldLoad
    expect(wrapper.vm.routesLoading[venue.id]).toBe(true)

    latestRequest.resolve([{ id: 2, routeName: '最新线路' }])
    await latestLoad
    expect(wrapper.vm.routesLoading[venue.id]).toBeUndefined()
    expect(wrapper.vm.routesMap[venue.id]).toEqual([{ id: 2, routeName: '最新线路' }])
  })

  it('does not write venue results after the component is unmounted', async () => {
    let resolveVenues
    api.venuesPage.mockReturnValueOnce(new Promise((resolve) => { resolveVenues = resolve }))
    const wrapper = mountPage()

    wrapper.unmount()
    resolveVenues({ records: [venue], total: 1 })
    await flushPromises()

    expect(wrapper.vm.table.records).toEqual([])
    expect(wrapper.vm.table.total).toBe(0)
  })

  it('does not let an expired route request overwrite the latest result', async () => {
    let resolveOldRoutes
    api.venueRoutes
      .mockReturnValueOnce(new Promise((resolve) => { resolveOldRoutes = resolve }))
      .mockResolvedValueOnce([{ id: 2, routeName: '最新线路' }])
    const wrapper = mountPage()
    await flushPromises()

    const oldRequest = wrapper.vm.loadRoutes(venue.id)
    await wrapper.vm.loadRoutes(venue.id)
    resolveOldRoutes([{ id: 1, routeName: '过期线路' }])
    await oldRequest
    await flushPromises()

    expect(wrapper.vm.routesMap[venue.id]).toEqual([{ id: 2, routeName: '最新线路' }])
  })

  it('does not write route results after the component is unmounted', async () => {
    let resolveRoutes
    api.venueRoutes.mockReturnValueOnce(new Promise((resolve) => { resolveRoutes = resolve }))
    const wrapper = mountPage()
    await flushPromises()

    const pending = wrapper.vm.loadRoutes(venue.id)
    wrapper.unmount()
    resolveRoutes([{ id: 1, routeName: '过期线路' }])
    await pending

    expect(wrapper.vm.routesMap[venue.id]).toBeUndefined()
  })

  it('does not write geocoded coordinates after the component is unmounted', async () => {
    let resolveGeocode
    api.venueGeocode.mockReturnValueOnce(new Promise((resolve) => { resolveGeocode = resolve }))
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openVenue()
    wrapper.vm.vForm.address = venue.address
    const pending = wrapper.vm.fillCoordsFromAddress()
    wrapper.unmount()
    resolveGeocode({ longitude: 116.4, latitude: 39.9 })
    await pending

    expect(wrapper.vm.vForm.longitude).toBeUndefined()
    expect(wrapper.vm.vForm.latitude).toBeUndefined()
  })

  it('does not apply geocode success after the venue form switches context', async () => {
    const geocodeRequest = deferred()
    api.venueGeocode.mockReturnValueOnce(geocodeRequest.promise)
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openVenue(venue)
    const pending = wrapper.vm.fillCoordsFromAddress()
    await flushPromises()
    wrapper.vm.openVenue({ ...venue, id: 8, name: '西城考场', longitude: 117.2, latitude: 40.1 })

    geocodeRequest.resolve({ longitude: 120.5, latitude: 30.5, formattedAddress: '旧表单地址' })
    await pending

    expect(wrapper.vm.vForm.longitude).toBe(117.2)
    expect(wrapper.vm.vForm.latitude).toBe(40.1)
    expect(message.success).not.toHaveBeenCalled()
  })

  it('does not apply geocode errors after the venue form closes', async () => {
    const geocodeRequest = deferred()
    api.venueGeocode.mockReturnValueOnce(geocodeRequest.promise)
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openVenue(venue)
    const pending = wrapper.vm.fillCoordsFromAddress()
    await flushPromises()
    wrapper.vm.onVenueDlgClosed()

    geocodeRequest.reject(new Error('旧表单解析失败'))
    await pending

    expect(wrapper.vm.geoError).toBe('')
    expect(message.error).not.toHaveBeenCalled()
  })

  it('ignores a geocode result when the address changes while it is pending', async () => {
    const geocodeRequest = deferred()
    api.venueGeocode.mockReturnValueOnce(geocodeRequest.promise)
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openVenue({ ...venue, longitude: null, latitude: null, address: '旧地址' })
    const pending = wrapper.vm.fillCoordsFromAddress()
    await flushPromises()
    await wrapper.find('textarea').setValue('新地址')

    expect(wrapper.vm.geoLoading).toBe(false)

    geocodeRequest.resolve({ longitude: 120.5, latitude: 30.5, formattedAddress: '旧地址' })
    await pending

    expect(wrapper.vm.vForm.longitude).toBeUndefined()
    expect(wrapper.vm.vForm.latitude).toBeUndefined()
    expect(wrapper.vm.geoError).toBe('')
    expect(wrapper.vm.geoLoading).toBe(false)
    expect(message.success).not.toHaveBeenCalled()
  })

  it('ignores a geocode error when the address changes while it is pending', async () => {
    const geocodeRequest = deferred()
    api.venueGeocode.mockReturnValueOnce(geocodeRequest.promise)
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openVenue({ ...venue, longitude: null, latitude: null, address: '旧地址' })
    const pending = wrapper.vm.fillCoordsFromAddress()
    await flushPromises()
    await wrapper.find('textarea').setValue('新地址')

    expect(wrapper.vm.geoLoading).toBe(false)

    geocodeRequest.reject(new Error('旧地址解析失败'))
    await pending

    expect(wrapper.vm.geoError).toBe('')
    expect(wrapper.vm.geoLoading).toBe(false)
    expect(message.error).not.toHaveBeenCalled()
  })

  it('does not send a route deletion when local routes are not loaded', async () => {
    const wrapper = mountPage()
    await flushPromises()

    await wrapper.vm.delRoute(9, venue.id)

    expect(api.routeDelete).not.toHaveBeenCalled()
    expect(wrapper.vm.routeDeleting[venue.id]).toBeUndefined()
    expect(message.success).not.toHaveBeenCalled()
    expect(message.error).not.toHaveBeenCalled()
  })

  it('does not send a route deletion when the local route id is absent', async () => {
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.routesMap[venue.id] = [{ id: 10, routeName: '其他线路' }]

    await wrapper.vm.delRoute(9, venue.id)

    expect(api.routeDelete).not.toHaveBeenCalled()
    expect(wrapper.vm.routeDeleting[venue.id]).toBeUndefined()
    expect(message.success).not.toHaveBeenCalled()
    expect(message.error).not.toHaveBeenCalled()
  })

  it('removes a deleted route before a pending refresh so repeated deletion sends only one request', async () => {
    let resolveRefresh
    api.venueRoutes.mockReturnValueOnce(new Promise((resolve) => { resolveRefresh = resolve }))
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.routesMap[venue.id] = [
      { id: 9, routeName: '待删除线路' },
      { id: 10, routeName: '保留线路' },
    ]

    const pending = wrapper.vm.delRoute(9, venue.id)
    await flushPromises()

    expect(message.success).toHaveBeenCalledWith('已删除')
    expect(api.venueRoutes).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.routeDeleting[venue.id]?.[9]).toBeUndefined()
    expect(wrapper.vm.routesMap[venue.id]).toEqual([{ id: 10, routeName: '保留线路' }])

    await wrapper.vm.delRoute(9, venue.id)
    expect(api.routeDelete).toHaveBeenCalledTimes(1)

    resolveRefresh([])
    await pending
  })

  it('invalidates pending venue requests when the venue dialog emits close', async () => {
    const saveRequest = deferred()
    const geocodeRequest = deferred()
    api.venueUpdate.mockReturnValueOnce(saveRequest.promise)
    api.venueGeocode.mockReturnValueOnce(geocodeRequest.promise)
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openVenue({ ...venue, longitude: null, latitude: null })
    await wrapper.vm.$nextTick()
    const pendingSave = wrapper.vm.saveVenue()
    const pendingGeocode = wrapper.vm.fillCoordsFromAddress()
    await wrapper.vm.$nextTick()

    expect(wrapper.vm.venueSaving).toBe(true)
    expect(wrapper.vm.geoLoading).toBe(true)

    await wrapper.get('[data-testid="close-venue-dialog"]').trigger('click')

    expect(wrapper.vm.vDlg).toBe(false)
    expect(wrapper.vm.venueSaving).toBe(false)
    expect(wrapper.vm.geoLoading).toBe(false)

    saveRequest.resolve({})
    geocodeRequest.resolve({ longitude: 120.5, latitude: 30.5, formattedAddress: '旧地址' })
    await Promise.all([pendingSave, pendingGeocode])
    await flushPromises()

    expect(api.venuesPage).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.vForm.longitude).toBeUndefined()
    expect(wrapper.vm.vForm.latitude).toBeUndefined()
    expect(wrapper.vm.geoError).toBe('')
    expect(message.success).not.toHaveBeenCalled()
  })

  it('does not refresh venues after a save resolves after unmount', async () => {
    let resolveSave
    api.venueUpdate.mockReturnValueOnce(new Promise((resolve) => { resolveSave = resolve }))
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openVenue(venue)
    const pending = wrapper.vm.saveVenue()
    wrapper.unmount()
    resolveSave({})
    await pending
    await flushPromises()

    expect(api.venuesPage).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.vDlg).toBe(true)
  })

  it('ignores a venue save from the previous edit object after switching forms', async () => {
    let resolveSave
    api.venueUpdate.mockReturnValueOnce(new Promise((resolve) => { resolveSave = resolve }))
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openVenue(venue)
    const pending = wrapper.vm.saveVenue()
    wrapper.vm.openVenue({ ...venue, id: 8, name: '西城考场' })
    resolveSave({})
    await pending
    await flushPromises()

    expect(message.success).not.toHaveBeenCalled()
    expect(wrapper.vm.vDlg).toBe(true)
    expect(wrapper.vm.venueEditId).toBe(8)
    expect(wrapper.vm.vForm.name).toBe('西城考场')
    expect(wrapper.vm.venueSaving).toBe(false)
    expect(wrapper.vm.venueFormError).toBe('')
    expect(api.venuesPage).toHaveBeenCalledTimes(1)
  })

  it('does not show route deletion success or refresh routes after unmount', async () => {
    let resolveDelete
    api.routeDelete.mockReturnValueOnce(new Promise((resolve) => { resolveDelete = resolve }))
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.routesMap[venue.id] = [{ id: 9, routeName: '待删除线路' }]

    const pending = wrapper.vm.delRoute(9, venue.id)
    wrapper.unmount()
    resolveDelete({})
    await pending
    await flushPromises()

    expect(message.success).not.toHaveBeenCalled()
    expect(api.venueRoutes).not.toHaveBeenCalled()
  })

  it('shows route deletion loading and ignores repeated clicks for the same route', async () => {
    let resolveDelete
    api.routeDelete.mockReturnValueOnce(new Promise((resolve) => { resolveDelete = resolve }))
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.routesMap[venue.id] = [
      { id: 7, routeName: '待删除线路' },
      { id: 10, routeName: '其他线路' },
    ]
    await wrapper.vm.$nextTick()

    const first = wrapper.vm.delRoute(7, venue.id)
    const second = wrapper.vm.delRoute(7, venue.id)
    await wrapper.vm.$nextTick()

    expect(api.routeDelete).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.routeDeleting[venue.id][7]).toBe(true)
    const deleteButton = wrapper.findAll('button').find((button) => button.text() === '删除')
    expect(deleteButton.attributes('disabled')).toBeDefined()
    expect(deleteButton.attributes('data-loading')).toBe('true')
    expect(wrapper.vm.routeDeleting[venue.id][10]).toBeUndefined()

    resolveDelete({})
    await Promise.all([first, second])
    expect(wrapper.vm.routeDeleting[venue.id]?.[7]).toBeUndefined()
  })

  it('releases venue saving as soon as save succeeds even when refresh is pending', async () => {
    let resolveRefresh
    api.venuesPage
      .mockResolvedValueOnce({ records: [venue], total: 1 })
      .mockReturnValueOnce(new Promise((resolve) => { resolveRefresh = resolve }))
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openVenue(venue)
    const pending = wrapper.vm.saveVenue()
    await flushPromises()

    expect(api.venueUpdate).toHaveBeenCalledTimes(1)
    expect(api.venuesPage).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.venueSaving).toBe(false)
    expect(wrapper.vm.vDlg).toBe(false)

    resolveRefresh({ records: [venue], total: 1 })
    await pending
  })

  it('releases route saving as soon as save succeeds even when refresh is pending', async () => {
    let resolveRefresh
    api.venueRoutes.mockReturnValueOnce(new Promise((resolve) => { resolveRefresh = resolve }))
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openRoute(venue)
    const pending = wrapper.vm.saveRoute()
    await flushPromises()

    expect(api.routeCreate).toHaveBeenCalledTimes(1)
    expect(api.venueRoutes).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.routeSaving).toBe(false)
    expect(wrapper.vm.rDlg).toBe(false)

    resolveRefresh([])
    await pending
  })

  it('ignores a route save from the previous edit object after switching forms', async () => {
    let resolveSave
    api.routeCreate.mockReturnValueOnce(new Promise((resolve) => { resolveSave = resolve }))
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openRoute(venue)
    const pending = wrapper.vm.saveRoute()
    wrapper.vm.openRoute({ ...venue, id: 8, name: '西城考场' })
    resolveSave({})
    await pending
    await flushPromises()

    expect(message.success).not.toHaveBeenCalled()
    expect(wrapper.vm.rDlg).toBe(true)
    expect(wrapper.vm.rForm.venueId).toBe(8)
    expect(wrapper.vm.routeSaving).toBe(false)
    expect(wrapper.vm.routeFormError).toBe('')
    expect(api.venueRoutes).toHaveBeenCalledTimes(0)
  })

  it('renders an actionable error when AMap construction fails', async () => {
    const mapError = new Error('地图实例初始化失败')
    amap.loadAmapScript.mockResolvedValueOnce({ Map: vi.fn(() => { throw mapError }) })
    const wrapper = mountPage()
    await flushPromises()

    await expect(wrapper.vm.openMap(venue)).resolves.toBeUndefined()
    expect(wrapper.text()).toContain('地图实例初始化失败')
    expect(wrapper.get('[data-testid="retry-venue-map"]').exists()).toBe(true)
  })

  it('keeps geocode failures inside the venue map dialog', async () => {
    api.venueGeocode.mockRejectedValueOnce(new Error('地址解析服务不可用'))
    const wrapper = mountPage()
    await flushPromises()

    await expect(wrapper.vm.openMap({ ...venue, longitude: null, latitude: null })).resolves.toBeUndefined()

    expect(wrapper.text()).toContain('地址解析服务不可用')
    expect(wrapper.get('[data-testid="retry-venue-map"]').exists()).toBe(true)
  })

  it('renders route drawing failures in the route map dialog', async () => {
    const drawError = new Error('路线图绘制失败')
    const routeMap = { destroy: vi.fn(), setFitView: vi.fn(() => { throw drawError }) }
    const polyline = { setMap: vi.fn() }
    const startMarker = { setMap: vi.fn() }
    const endMarker = { setMap: vi.fn() }
    amap.loadAmapScript.mockResolvedValueOnce({
      Map: vi.fn(() => routeMap),
      Polyline: vi.fn(() => polyline),
      Marker: vi.fn()
        .mockReturnValueOnce(startMarker)
        .mockReturnValueOnce(endMarker),
    })
    const wrapper = mountPage()
    await flushPromises()

    await expect(wrapper.vm.openRouteMap({ id: 9, routeName: '一号线' })).resolves.toBeUndefined()

    expect(wrapper.text()).toContain('路线图绘制失败')
    expect(wrapper.get('[data-testid="retry-route-map"]').exists()).toBe(true)
    expect(startMarker.setMap).toHaveBeenCalledWith(null)
    expect(endMarker.setMap).toHaveBeenCalledWith(null)
    expect(polyline.setMap).toHaveBeenCalledWith(null)
    expect(routeMap.destroy).toHaveBeenCalledTimes(1)
  })

  it('cleans a route marker when a later marker fails to initialize', async () => {
    const firstMarker = { setMap: vi.fn() }
    const routeMap = { destroy: vi.fn(), setFitView: vi.fn() }
    amap.loadAmapScript.mockResolvedValueOnce({
      Map: vi.fn(() => routeMap),
      Polyline: vi.fn(() => ({ setMap: vi.fn() })),
      Marker: vi.fn()
        .mockReturnValueOnce(firstMarker)
        .mockImplementationOnce(() => { throw new Error('终点标记创建失败') }),
    })
    const wrapper = mountPage()
    await flushPromises()

    await expect(wrapper.vm.openRouteMap({ id: 9, routeName: '一号线' })).resolves.toBeUndefined()

    expect(wrapper.text()).toContain('终点标记创建失败')
    expect(firstMarker.setMap).toHaveBeenCalledWith(null)
    expect(routeMap.destroy).toHaveBeenCalledTimes(1)
  })

  it('cleans route map objects when the route map dialog is closed', async () => {
    const routeMap = { destroy: vi.fn(), setFitView: vi.fn() }
    const polyline = { setMap: vi.fn() }
    const startMarker = { setMap: vi.fn() }
    const endMarker = { setMap: vi.fn() }
    amap.loadAmapScript.mockResolvedValueOnce({
      Map: vi.fn(() => routeMap),
      Polyline: vi.fn(() => polyline),
      Marker: vi.fn()
        .mockReturnValueOnce(startMarker)
        .mockReturnValueOnce(endMarker),
    })
    const wrapper = mountPage()
    await flushPromises()

    await wrapper.vm.openRouteMap({ id: 9, routeName: '一号线' })
    await wrapper.vm.$nextTick()
    wrapper.vm.routeMapDlg = false
    wrapper.vm.destroyRouteMap()

    expect(startMarker.setMap).toHaveBeenCalledWith(null)
    expect(endMarker.setMap).toHaveBeenCalledWith(null)
    expect(polyline.setMap).toHaveBeenCalledWith(null)
    expect(routeMap.destroy).toHaveBeenCalledTimes(1)
  })

  it('cleans route map objects when the component is unmounted', async () => {
    const routeMap = { destroy: vi.fn(), setFitView: vi.fn() }
    const polyline = { setMap: vi.fn() }
    const startMarker = { setMap: vi.fn() }
    const endMarker = { setMap: vi.fn() }
    amap.loadAmapScript.mockResolvedValueOnce({
      Map: vi.fn(() => routeMap),
      Polyline: vi.fn(() => polyline),
      Marker: vi.fn()
        .mockReturnValueOnce(startMarker)
        .mockReturnValueOnce(endMarker),
    })
    const wrapper = mountPage()
    await flushPromises()

    await wrapper.vm.openRouteMap({ id: 9, routeName: '一号线' })
    wrapper.unmount()

    expect(startMarker.setMap).toHaveBeenCalledWith(null)
    expect(endMarker.setMap).toHaveBeenCalledWith(null)
    expect(polyline.setMap).toHaveBeenCalledWith(null)
    expect(routeMap.destroy).toHaveBeenCalledTimes(1)
  })

  it('does not initialize a map after the map flow is closed', async () => {
    let resolveGeocode
    api.venueGeocode.mockReturnValueOnce(new Promise((resolve) => { resolveGeocode = resolve }))
    const mapConstructor = vi.fn()
    amap.loadAmapScript.mockResolvedValue({ Map: mapConstructor })
    const wrapper = mountPage()
    await flushPromises()

    const pending = wrapper.vm.openMap({ ...venue, longitude: null, latitude: null })
    wrapper.vm.destroyMap()
    resolveGeocode({ longitude: 116.4, latitude: 39.9 })
    await pending

    expect(mapConstructor).not.toHaveBeenCalled()
  })

  it('cleans map objects when the map dialog is closed through its close event', async () => {
    const mapInstance = { destroy: vi.fn() }
    const mapMarker = { setMap: vi.fn() }
    const mapConstructor = vi.fn(() => mapInstance)
    amap.loadAmapScript.mockResolvedValueOnce({
      Map: mapConstructor,
      Marker: vi.fn(() => mapMarker),
    })
    const wrapper = mountPage()
    await flushPromises()

    await wrapper.vm.openMap(venue)
    expect(wrapper.vm.mapDlg).toBe(true)
    expect(mapConstructor).toHaveBeenCalledTimes(1)

    await wrapper.get('[data-testid="close-venue-map-dialog"]').trigger('click')

    expect(wrapper.vm.mapDlg).toBe(false)
    expect(mapMarker.setMap).toHaveBeenCalledWith(null)
    expect(mapInstance.destroy).toHaveBeenCalledTimes(1)
  })

  it('does not initialize a map after the component is unmounted', async () => {
    let resolveGeocode
    api.venueGeocode.mockReturnValueOnce(new Promise((resolve) => { resolveGeocode = resolve }))
    const mapConstructor = vi.fn()
    amap.loadAmapScript.mockResolvedValue({ Map: mapConstructor })
    const wrapper = mountPage()
    await flushPromises()

    const pending = wrapper.vm.openMap({ ...venue, longitude: null, latitude: null })
    wrapper.unmount()
    resolveGeocode({ longitude: 116.4, latitude: 39.9 })
    await pending

    expect(mapConstructor).not.toHaveBeenCalled()
  })

  it('keeps venue form state and shows save failures', async () => {
    api.venueUpdate.mockRejectedValueOnce(new Error('保存失败'))
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openVenue(venue)
    wrapper.vm.vForm.name = '修改后的考场'
    await expect(wrapper.vm.saveVenue()).resolves.toBeUndefined()

    expect(wrapper.vm.vDlg).toBe(true)
    expect(wrapper.vm.vForm.name).toBe('修改后的考场')
    expect(wrapper.text()).toContain('保存失败')
  })

  it('allows only one venue save while showing precise loading and disabled state', async () => {
    let resolveSave
    api.venueUpdate.mockReturnValueOnce(new Promise((resolve) => { resolveSave = resolve }))
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openVenue(venue)
    const first = wrapper.vm.saveVenue()
    const second = wrapper.vm.saveVenue()
    await wrapper.vm.$nextTick()

    const saveButton = wrapper.get('[data-testid="save-venue"]')
    expect(api.venueUpdate).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.venueSaving).toBe(true)
    expect(saveButton.attributes('disabled')).toBeDefined()
    expect(saveButton.attributes('data-loading')).toBe('true')

    resolveSave({})
    await first
    await second
    expect(wrapper.vm.venueSaving).toBe(false)
    expect(wrapper.vm.vDlg).toBe(false)
  })

  it('keeps venue values and permits retry after a failed save', async () => {
    api.venueUpdate.mockRejectedValueOnce(new Error('考场保存失败')).mockResolvedValueOnce({})
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openVenue(venue)
    wrapper.vm.vForm.name = '可重试的考场'
    await wrapper.vm.saveVenue()

    expect(wrapper.vm.vForm.name).toBe('可重试的考场')
    expect(wrapper.vm.vDlg).toBe(true)
    expect(wrapper.vm.venueSaving).toBe(false)
    expect(wrapper.get('[data-testid="save-venue"]').attributes('disabled')).toBeUndefined()

    await wrapper.vm.saveVenue()
    expect(api.venueUpdate).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.vDlg).toBe(false)
  })

  it('shows a retry action when route planning fails', async () => {
    api.routePlannedPath.mockRejectedValueOnce(new Error('路径规划服务不可用'))
    const wrapper = mountPage()
    await flushPromises()

    await expect(wrapper.vm.openRouteMap({ id: 9, routeName: '一号线' })).resolves.toBeUndefined()
    expect(wrapper.text()).toContain('路径规划服务不可用')
    expect(wrapper.get('[data-testid="retry-route-map"]').exists()).toBe(true)
  })

  it('renders script loading failures with a map retry action', async () => {
    amap.loadAmapScript.mockRejectedValueOnce(new Error('高德脚本加载失败'))
    const wrapper = mountPage()
    await flushPromises()

    await expect(wrapper.vm.openMap(venue)).resolves.toBeUndefined()

    expect(wrapper.text()).toContain('高德脚本加载失败')
    const retry = wrapper.get('[data-testid="retry-venue-map"]')
    expect(retry.exists()).toBe(true)

    await retry.trigger('click')
    await flushPromises()

    expect(amap.loadAmapScript).toHaveBeenCalledTimes(2)
    expect(wrapper.find('[data-testid="retry-venue-map"]').exists()).toBe(false)
  })

  it('keeps route form state when saving fails', async () => {
    api.routeCreate.mockRejectedValueOnce(new Error('线路保存失败'))
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openRoute(venue)
    wrapper.vm.rForm.routeName = '修改后的线路'
    await expect(wrapper.vm.saveRoute()).resolves.toBeUndefined()

    expect(wrapper.vm.rDlg).toBe(true)
    expect(wrapper.vm.rForm.routeName).toBe('修改后的线路')
    expect(wrapper.text()).toContain('线路保存失败')
  })

  it('rejects invalid route path JSON and invalid points before creating a route', async () => {
    const wrapper = mountPage()
    await flushPromises()

    for (const routePathJson of ['{', '[[116.4,39.9]]', '[[116.4,39.9],[116.41]]', '[[116.4,39.9],[bad,39.91]]']) {
      wrapper.vm.openRoute(venue)
      wrapper.vm.rForm.routePathJson = routePathJson

      await wrapper.vm.saveRoute()

      expect(wrapper.vm.hasRoutePath({ routePathJson })).toBe(false)
      expect(api.routeCreate).not.toHaveBeenCalled()
      expect(api.routeUpdate).not.toHaveBeenCalled()
      expect(wrapper.text()).toContain('路径规划锚点须为至少 2 个点的 JSON 数组')
    }
  })

  it('uses the same complete-point rule for route updates and route availability', async () => {
    const wrapper = mountPage()
    await flushPromises()

    const invalidPath = '[[116.4,39.9],[116.41,"bad"]]'
    expect(wrapper.vm.hasRoutePath({ routePathJson: invalidPath })).toBe(false)
    expect(wrapper.vm.hasRoutePath({ routePathJson: '[[116.4,39.9],[116.41,39.91]]' })).toBe(true)

    wrapper.vm.openRoute(venue, { id: 9, routeName: '一号线', routePathJson: invalidPath })
    await wrapper.vm.saveRoute()

    expect(api.routeUpdate).not.toHaveBeenCalled()
    expect(api.routeCreate).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('路径规划锚点须为至少 2 个点的 JSON 数组')
  })

  it('allows only one route save while showing precise loading and disabled state', async () => {
    let resolveSave
    api.routeCreate.mockReturnValueOnce(new Promise((resolve) => { resolveSave = resolve }))
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openRoute(venue)
    const first = wrapper.vm.saveRoute()
    const second = wrapper.vm.saveRoute()
    await wrapper.vm.$nextTick()

    const saveButton = wrapper.get('[data-testid="save-route"]')
    expect(api.routeCreate).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.routeSaving).toBe(true)
    expect(saveButton.attributes('disabled')).toBeDefined()
    expect(saveButton.attributes('data-loading')).toBe('true')

    resolveSave({})
    await first
    await second
    expect(wrapper.vm.routeSaving).toBe(false)
    expect(wrapper.vm.rDlg).toBe(false)
  })

  it('keeps route values and permits retry after a failed save', async () => {
    api.routeCreate.mockRejectedValueOnce(new Error('线路保存失败')).mockResolvedValueOnce({})
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openRoute(venue)
    wrapper.vm.rForm.routeName = '可重试的线路'
    await wrapper.vm.saveRoute()

    expect(wrapper.vm.rForm.routeName).toBe('可重试的线路')
    expect(wrapper.vm.rDlg).toBe(true)
    expect(wrapper.vm.routeSaving).toBe(false)
    expect(wrapper.get('[data-testid="save-route"]').attributes('disabled')).toBeUndefined()

    await wrapper.vm.saveRoute()
    expect(api.routeCreate).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.rDlg).toBe(false)
  })

  it('shows route delete failures in the expanded route area', async () => {
    api.routeDelete.mockRejectedValueOnce(new Error('线路删除失败'))
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.routesMap[venue.id] = [{ id: 9, routeName: '待删除线路' }]

    await expect(wrapper.vm.delRoute(9, venue.id)).resolves.toBeUndefined()
    expect(wrapper.text()).toContain('线路删除失败')
    expect(wrapper.get('[data-testid="retry-routes-7"]').exists()).toBe(true)
  })
})

function deferred() {
  let resolve
  let reject
  const promise = new Promise((promiseResolve, promiseReject) => {
    resolve = promiseResolve
    reject = promiseReject
  })
  return { promise, resolve, reject }
}
