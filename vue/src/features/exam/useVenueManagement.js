import { computed, nextTick, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  routeCreate,
  routeDelete,
  routePlannedPath,
  routeUpdate,
  venueCreate,
  venueGeocode,
  venueRoutes,
  venuesPage,
  venueUpdate,
} from '@/api/biz'
import { loadAmapScript } from '@/utils/amapLoader'

export function fmtCoord(v) {
  if (v == null || v === '') return '—'
  return Number(v).toFixed(4)
}

export function parseRoutePathJson(routePathJson) {
  if (typeof routePathJson !== 'string' || !routePathJson.trim()) return null
  try {
    const points = JSON.parse(routePathJson)
    if (!Array.isArray(points) || points.length < 2) return null
    if (
      !points.every(
        (point) =>
          Array.isArray(point)
          && point.length >= 2
          && typeof point[0] === 'number'
          && typeof point[1] === 'number'
          && Number.isFinite(point[0])
          && Number.isFinite(point[1]),
      )
    ) {
      return null
    }
    return points
  } catch {
    return null
  }
}

export function hasRoutePath(r) {
  return Boolean(parseRoutePathJson(r?.routePathJson))
}

export function useVenueManagement() {
  const loading = ref(false)
  const refreshing = ref(false)
  const geoLoading = ref(false)
  const geoError = ref('')
  const pageError = ref('')
  const query = reactive({ current: 1, size: 10, keyword: '' })
  const table = reactive({ records: [], total: 0 })
  const expandedVenueIds = ref(new Set())
  const routesMap = reactive({})
  const routesError = reactive({})
  const routesLoading = reactive({})
  const routeDeleting = reactive({})

  const vDlg = ref(false)
  const venueEditId = ref(null)
  const venueFormError = ref('')
  const venueSaving = ref(false)
  const vForm = reactive({
    name: '',
    address: '',
    phone: '',
    region: '',
    remark: '',
    longitude: undefined,
    latitude: undefined,
  })

  const rDlg = ref(false)
  const routeFormError = ref('')
  const routeSaving = ref(false)
  const rForm = reactive({
    id: null,
    venueId: null,
    routeName: '',
    mapImageUrl: '',
    routePathJson: '',
    routeDesc: '',
    sortOrder: 0,
  })

  const deleteConfirmOpen = ref(false)
  const pendingDeleteTarget = ref(null)
  const deleteConfirmDescription = computed(() => {
    const name = pendingDeleteTarget.value?.routeName
    return name
      ? `确认删除线路「${name}」吗？删除后线路及其路径规划锚点将无法恢复。`
      : '删除后该考试线路及其路径规划锚点将无法恢复，是否继续？'
  })

  const routeMapDlg = ref(false)
  const routeMapRoute = ref(null)
  const routeMapContainerRef = ref(null)
  const routeMapHint = ref('')
  const routeMapError = ref(false)
  let routeMapInstance = null
  let routePolyline = null
  const routeMarkers = []

  const routeTipsOpen = ref(false)
  const routeTipsTarget = ref(null)
  const routeTipsVenueName = ref('')
  const lightingSimOpen = ref(false)

  const mapDlg = ref(false)
  const mapTarget = ref(null)
  const mapContainerRef = ref(null)
  const mapHint = ref('')
  const mapError = ref(false)
  let mapInstance = null
  let mapMarker = null

  let disposed = false
  let hasLoadedOnce = false
  let mapFlowId = 0
  let routeMapFlowId = 0
  let venueRequestId = 0
  const routeRequestIds = {}
  const routeDeleteRequestIds = {}
  let geocodeRequestId = 0
  let venueSaveRequestId = 0
  let routeSaveRequestId = 0
  let venueFormContextId = 0
  let routeFormContextId = 0

  function setMapContainer(el) {
    mapContainerRef.value = el
  }

  function setRouteMapContainer(el) {
    routeMapContainerRef.value = el
  }

  function isRequestActive(requestId, latestRequestId) {
    return !disposed && requestId === latestRequestId
  }

  function messageFromError(error, fallback) {
    return error?.response?.data?.message || error?.message || fallback
  }

  function safeCall(fn) {
    try {
      fn()
    } catch (_) {}
  }

  function disposeMapObjects(instance, polyline, markers = []) {
    markers.forEach((marker) => safeCall(() => marker.setMap(null)))
    safeCall(() => polyline?.setMap(null))
    safeCall(() => instance?.destroy())
  }

  function openRouteTips(venue, route) {
    routeTipsVenueName.value = venue?.name || ''
    routeTipsTarget.value = route || null
    routeTipsOpen.value = true
  }

  function isVenueExpanded(venueId) {
    return expandedVenueIds.value.has(venueId)
  }

  function setVenueExpanded(venueId, expanded) {
    const next = new Set(expandedVenueIds.value)
    if (expanded) {
      next.add(venueId)
    } else {
      next.delete(venueId)
    }
    expandedVenueIds.value = next
  }

  async function load({ background = false } = {}) {
    const requestId = ++venueRequestId
    if (background) {
      refreshing.value = true
    } else {
      loading.value = true
      pageError.value = ''
    }
    try {
      const res = await venuesPage({
        current: query.current,
        size: query.size,
        keyword: query.keyword,
      })
      if (!isRequestActive(requestId, venueRequestId)) return
      table.records = Array.isArray(res?.records) ? res.records : []
      table.total = Number(res?.total || 0)
      hasLoadedOnce = true
      pageError.value = ''
    } catch (error) {
      if (!isRequestActive(requestId, venueRequestId)) return
      if (!background) {
        pageError.value = messageFromError(error, '考场数据加载失败，请稍后重试')
      }
    } finally {
      if (isRequestActive(requestId, venueRequestId)) {
        loading.value = false
        refreshing.value = false
      }
    }
  }

  function handleSearch() {
    query.current = 1
    return load()
  }

  function handleClearSearch() {
    query.keyword = ''
    query.current = 1
    return load()
  }

  async function loadRoutes(venueId) {
    if (disposed) return
    const requestId = (routeRequestIds[venueId] || 0) + 1
    routeRequestIds[venueId] = requestId
    routesLoading[venueId] = true
    delete routesError[venueId]
    try {
      const routes = await venueRoutes(venueId)
      if (!isRequestActive(requestId, routeRequestIds[venueId])) return
      routesMap[venueId] = Array.isArray(routes) ? routes : []
    } catch (error) {
      if (!isRequestActive(requestId, routeRequestIds[venueId])) return
      routesError[venueId] = messageFromError(error, '线路数据加载失败，请稍后重试')
    } finally {
      if (isRequestActive(requestId, routeRequestIds[venueId])) delete routesLoading[venueId]
    }
  }

  async function toggleVenueRoutes(row) {
    if (!row || row.id == null) return
    if (isVenueExpanded(row.id)) {
      setVenueExpanded(row.id, false)
      return
    }
    setVenueExpanded(row.id, true)
    await loadRoutes(row.id)
  }

  async function onExpand(row, expandedRows) {
    if (!row || row.id == null) return
    const expanded = Array.isArray(expandedRows) && expandedRows.some((r) => r.id === row.id)
    setVenueExpanded(row.id, expanded)
    if (expanded) {
      await loadRoutes(row.id)
    }
  }

  function invalidateGeocodeContext() {
    geocodeRequestId += 1
    geoLoading.value = false
  }

  function onVenueAddressInput() {
    invalidateGeocodeContext()
  }

  function onVenueDlgClosed() {
    venueFormContextId += 1
    venueSaving.value = false
    invalidateGeocodeContext()
    venueEditId.value = null
    venueFormError.value = ''
    geoError.value = ''
  }

  function handleVenueDlgOpenChange(nextOpen) {
    vDlg.value = Boolean(nextOpen)
    if (!nextOpen) {
      onVenueDlgClosed()
    }
  }

  function openVenue(row) {
    venueFormContextId += 1
    venueSaving.value = false
    invalidateGeocodeContext()
    venueFormError.value = ''
    geoError.value = ''
    if (row && row.id) {
      venueEditId.value = row.id
      Object.assign(vForm, {
        name: row.name || '',
        address: row.address || '',
        phone: row.phone || '',
        region: row.region || '',
        remark: row.remark || '',
        longitude: row.longitude != null ? Number(row.longitude) : undefined,
        latitude: row.latitude != null ? Number(row.latitude) : undefined,
      })
    } else {
      venueEditId.value = null
      Object.assign(vForm, {
        name: '',
        address: '',
        phone: '',
        region: '',
        remark: '',
        longitude: undefined,
        latitude: undefined,
      })
    }
    vDlg.value = true
  }

  async function fillCoordsFromAddress() {
    const address = vForm.address?.trim()
    if (!address) {
      ElMessage.warning('请先填写地址')
      return
    }
    const requestId = ++geocodeRequestId
    const contextId = venueFormContextId
    geoLoading.value = true
    geoError.value = ''
    try {
      const pt = await venueGeocode(address)
      if (!isRequestActive(requestId, geocodeRequestId) || contextId !== venueFormContextId || vForm.address.trim() !== address) return
      vForm.longitude = Number(pt.longitude)
      vForm.latitude = Number(pt.latitude)
      ElMessage.success(pt.formattedAddress ? `已解析：${pt.formattedAddress}` : '坐标已更新')
    } catch (error) {
      if (!isRequestActive(requestId, geocodeRequestId) || contextId !== venueFormContextId || vForm.address.trim() !== address) return
      geoError.value = messageFromError(error, '地址解析失败，请稍后重试')
    } finally {
      if (isRequestActive(requestId, geocodeRequestId) && contextId === venueFormContextId && vForm.address.trim() === address) {
        geoLoading.value = false
      }
    }
  }

  async function saveVenue() {
    if (venueSaving.value) return
    const requestId = ++venueSaveRequestId
    const contextId = venueFormContextId
    venueSaving.value = true
    venueFormError.value = ''
    try {
      if (venueEditId.value) {
        await venueUpdate(venueEditId.value, vForm)
      } else {
        await venueCreate(vForm)
      }
      if (!isRequestActive(requestId, venueSaveRequestId) || contextId !== venueFormContextId) return
      ElMessage.success('已保存')
      handleVenueDlgOpenChange(false)
      void load()
    } catch (error) {
      if (!isRequestActive(requestId, venueSaveRequestId) || contextId !== venueFormContextId) return
      venueFormError.value = messageFromError(error, '考场保存失败，请检查后重试')
    } finally {
      if (isRequestActive(requestId, venueSaveRequestId) && contextId === venueFormContextId) {
        venueSaving.value = false
      }
    }
  }

  function openRoute(venue, existing = null) {
    routeFormContextId += 1
    routeSaving.value = false
    routeFormError.value = ''
    if (existing) {
      Object.assign(rForm, {
        id: existing.id,
        venueId: venue.id,
        routeName: existing.routeName || '',
        mapImageUrl: existing.mapImageUrl || '',
        routePathJson: existing.routePathJson || '',
        routeDesc: existing.routeDesc || '',
        sortOrder: existing.sortOrder ?? 0,
      })
    } else {
      Object.assign(rForm, {
        id: null,
        venueId: venue.id,
        routeName: '',
        mapImageUrl: '',
        routePathJson: '',
        routeDesc: '',
        sortOrder: 0,
      })
    }
    rDlg.value = true
  }

  function onRouteDlgClosed() {
    routeFormContextId += 1
    routeSaving.value = false
  }

  function handleRouteDlgOpenChange(nextOpen) {
    rDlg.value = Boolean(nextOpen)
    if (!nextOpen) {
      onRouteDlgClosed()
    }
  }

  async function saveRoute() {
    if (routeSaving.value) return
    routeFormError.value = ''
    if (rForm.routePathJson?.trim() && !parseRoutePathJson(rForm.routePathJson)) {
      routeFormError.value = '路径规划锚点须为至少 2 个点的 JSON 数组，例如 [[lng,lat],[lng,lat]]'
      return
    }
    const requestId = ++routeSaveRequestId
    const contextId = routeFormContextId
    routeSaving.value = true
    const venueId = rForm.venueId
    try {
      if (rForm.id) {
        await routeUpdate(rForm.id, rForm)
      } else {
        await routeCreate(venueId, rForm)
      }
      if (!isRequestActive(requestId, routeSaveRequestId) || contextId !== routeFormContextId) return
      ElMessage.success('已保存')
      handleRouteDlgOpenChange(false)
      void loadRoutes(venueId)
    } catch (error) {
      if (!isRequestActive(requestId, routeSaveRequestId) || contextId !== routeFormContextId) return
      routeFormError.value = messageFromError(error, '线路保存失败，请检查后重试')
    } finally {
      if (isRequestActive(requestId, routeSaveRequestId) && contextId === routeFormContextId) {
        routeSaving.value = false
      }
    }
  }

  function requestDeleteRoute(route, venueId) {
    pendingDeleteTarget.value = { id: route.id, venueId, routeName: route.routeName }
    deleteConfirmOpen.value = true
  }

  function confirmDeleteRoute() {
    const target = pendingDeleteTarget.value
    deleteConfirmOpen.value = false
    pendingDeleteTarget.value = null
    if (target) {
      void delRoute(target.id, target.venueId)
    }
  }

  async function delRoute(id, venueId) {
    const routes = routesMap[venueId]
    if (!Array.isArray(routes) || !routes.some((route) => route.id === id)) return
    if (!routeDeleting[venueId]) routeDeleting[venueId] = {}
    if (routeDeleting[venueId][id]) return
    routeDeleting[venueId][id] = true
    if (!routeDeleteRequestIds[venueId]) routeDeleteRequestIds[venueId] = {}
    const requestId = (routeDeleteRequestIds[venueId][id] || 0) + 1
    routeDeleteRequestIds[venueId][id] = requestId
    try {
      await routeDelete(id)
      if (!isRequestActive(requestId, routeDeleteRequestIds[venueId][id])) return
      if (Array.isArray(routesMap[venueId])) {
        routesMap[venueId] = routesMap[venueId].filter((route) => route.id !== id)
      }
      delete routeDeleting[venueId][id]
      ElMessage.success('已删除')
      void loadRoutes(venueId)
    } catch (error) {
      if (!isRequestActive(requestId, routeDeleteRequestIds[venueId][id])) return
      routesError[venueId] = messageFromError(error, '线路删除失败，请重试')
    } finally {
      if (isRequestActive(requestId, routeDeleteRequestIds[venueId][id])) {
        delete routeDeleting[venueId][id]
      }
    }
  }

  function clearRouteMapObjects() {
    disposeMapObjects(routeMapInstance, routePolyline, routeMarkers)
    routeMarkers.length = 0
    routePolyline = null
    routeMapInstance = null
  }

  function cancelRouteMap() {
    routeMapFlowId += 1
  }

  function destroyRouteMap() {
    cancelRouteMap()
    clearRouteMapObjects()
    routeMapHint.value = ''
    routeMapError.value = false
  }

  function handleRouteMapDlgOpenChange(nextOpen) {
    routeMapDlg.value = Boolean(nextOpen)
    if (!nextOpen) {
      destroyRouteMap()
    }
  }

  function isRouteMapActive(flowId) {
    return !disposed && routeMapDlg.value && flowId === routeMapFlowId
  }

  async function openRouteMap(route) {
    const flowId = ++routeMapFlowId
    routeMapRoute.value = route
    routeMapDlg.value = true
    routeMapError.value = false
    routeMapHint.value = '正在请求高德路径规划…'
    clearRouteMapObjects()
    try {
      await nextTick()
      if (!isRouteMapActive(flowId)) return
      const plan = await routePlannedPath(route.id)
      if (!isRouteMapActive(flowId)) return
      const normalized = (plan.path || [])
        .map((p) => [Number(p[0]), Number(p[1])])
        .filter((x) => Number.isFinite(x[0]) && Number.isFinite(x[1]))
      if (normalized.length < 2) {
        throw new Error('未获得有效路线，请检查锚点或稍后再试')
      }
      const amapKey = import.meta.env.VITE_AMAP_KEY
      const amapSec = import.meta.env.VITE_AMAP_SECURITY_JS_CODE
      const loadedAmap = await loadAmapScript(amapKey, amapSec)
      if (!isRouteMapActive(flowId)) return
      const AMap = loadedAmap || window.AMap
      if (!AMap) throw new Error('高德地图 API 未就绪，请重试')
      if (!routeMapContainerRef.value) {
        await nextTick()
        if (!isRouteMapActive(flowId)) return
      }

      const center = normalized[Math.floor(normalized.length / 2)]
      let createdMap = null
      let createdPolyline = null
      const createdMarkers = []
      try {
        createdMap = new AMap.Map(routeMapContainerRef.value, { zoom: 16, center, viewMode: '2D' })
        if (!createdMap) throw new Error('高德地图实例初始化失败，请重试')
        createdPolyline = new AMap.Polyline({
          path: normalized,
          strokeColor: '#2563eb',
          strokeWeight: 6,
          strokeOpacity: 0.92,
          lineJoin: 'round',
          lineCap: 'round',
          map: createdMap,
        })
        const startMarker = new AMap.Marker({ position: normalized[0], title: '起点', map: createdMap })
        createdMarkers.push(startMarker)
        const endMarker = new AMap.Marker({ position: normalized[normalized.length - 1], title: '终点', map: createdMap })
        createdMarkers.push(endMarker)
        createdMap.setFitView([createdPolyline], false, [56, 56, 56, 56])
      } catch (error) {
        disposeMapObjects(createdMap, createdPolyline, createdMarkers)
        throw error
      }
      if (!isRouteMapActive(flowId)) {
        disposeMapObjects(createdMap, createdPolyline, createdMarkers)
        return
      }
      routeMapInstance = createdMap
      routePolyline = createdPolyline
      routeMarkers.push(...createdMarkers)
      const modeLabel = {
        DRIVING: '驾车规划',
        WALKING_SEGMENT: '步行分段',
        ANCHOR_STRAIGHT: '锚点直连',
      }
      const bits = [modeLabel[plan.planMode] || plan.planMode]
      if (plan.distanceMeters != null && plan.distanceMeters > 0) {
        bits.push(
          plan.distanceMeters >= 1000
            ? `约 ${(plan.distanceMeters / 1000).toFixed(1)} km`
            : `约 ${plan.distanceMeters} m`,
        )
      }
      if (plan.durationSeconds != null && plan.durationSeconds > 0) {
        bits.push(`约 ${Math.round(plan.durationSeconds / 60)} 分钟`)
      }
      routeMapHint.value = bits.filter(Boolean).join(' · ')
    } catch (error) {
      if (isRouteMapActive(flowId)) {
        routeMapError.value = true
        routeMapHint.value = messageFromError(error, '路线地图加载失败，请重试')
      }
    }
  }

  function retryRouteMap() {
    if (routeMapRoute.value) void openRouteMap(routeMapRoute.value)
  }

  function clearMapObjects() {
    disposeMapObjects(mapInstance, null, mapMarker ? [mapMarker] : [])
    mapInstance = null
    mapMarker = null
  }

  function cancelMap() {
    mapFlowId += 1
  }

  function destroyMap() {
    cancelMap()
    clearMapObjects()
    mapHint.value = ''
    mapError.value = false
  }

  function handleMapDlgOpenChange(nextOpen) {
    mapDlg.value = Boolean(nextOpen)
    if (!nextOpen) {
      destroyMap()
    }
  }

  function isMapActive(flowId) {
    return !disposed && mapDlg.value && flowId === mapFlowId
  }

  async function openMap(row) {
    const flowId = ++mapFlowId
    mapTarget.value = row
    mapDlg.value = true
    mapError.value = false
    mapHint.value = '正在加载地图…'
    clearMapObjects()
    try {
      await nextTick()
      if (!isMapActive(flowId)) return
      let lng = row.longitude != null ? Number(row.longitude) : NaN
      let lat = row.latitude != null ? Number(row.latitude) : NaN
      if ((!Number.isFinite(lng) || !Number.isFinite(lat)) && row.address) {
        try {
          const pt = await venueGeocode(row.address)
          if (!isMapActive(flowId)) return
          lng = Number(pt.longitude)
          lat = Number(pt.latitude)
        } catch (error) {
          if (isMapActive(flowId)) {
            mapError.value = true
            mapHint.value = messageFromError(error, '地址解析失败，请重试或补全考场坐标')
          }
          return
        }
      }
      if (!Number.isFinite(lng) || !Number.isFinite(lat)) {
        throw new Error('该考场暂无坐标与可用地址，无法展示地图')
      }
      const amapKey = import.meta.env.VITE_AMAP_KEY
      const amapSec = import.meta.env.VITE_AMAP_SECURITY_JS_CODE
      const loadedAmap = await loadAmapScript(amapKey, amapSec)
      if (!isMapActive(flowId)) return
      const AMap = loadedAmap || window.AMap
      if (!AMap) throw new Error('高德地图 API 未就绪，请重试')
      if (!mapContainerRef.value) {
        await nextTick()
        if (!isMapActive(flowId)) return
      }
      let createdMap = null
      let createdMarker = null
      try {
        createdMap = new AMap.Map(mapContainerRef.value, { zoom: 16, center: [lng, lat], viewMode: '2D' })
        if (!createdMap) throw new Error('高德地图实例初始化失败，请重试')
        createdMarker = new AMap.Marker({ position: [lng, lat], map: createdMap })
      } catch (error) {
        disposeMapObjects(createdMap, null, createdMarker ? [createdMarker] : [])
        throw error
      }
      if (!isMapActive(flowId)) {
        disposeMapObjects(createdMap, null, createdMarker ? [createdMarker] : [])
        return
      }
      mapInstance = createdMap
      mapMarker = createdMarker
      mapHint.value = ''
      if (typeof createdMap.resize === 'function') {
        globalThis.setTimeout(() => {
          if (isMapActive(flowId) && mapInstance === createdMap) {
            createdMap.resize?.()
          }
        }, 220)
      }
    } catch (error) {
      if (isMapActive(flowId)) {
        mapError.value = true
        mapHint.value = messageFromError(error, '地图加载失败，请重试')
      }
    }
  }

  function retryMap() {
    if (mapTarget.value) void openMap(mapTarget.value)
  }

  onMounted(() => {
    disposed = false
    void load()
  })

  onActivated(() => {
    if (!disposed && hasLoadedOnce && !pageError.value) {
      void load({ background: true })
    }
  })

  onDeactivated(() => {
    handleMapDlgOpenChange(false)
    handleRouteMapDlgOpenChange(false)
    handleVenueDlgOpenChange(false)
    handleRouteDlgOpenChange(false)
    routeTipsOpen.value = false
    lightingSimOpen.value = false
    deleteConfirmOpen.value = false
    pendingDeleteTarget.value = null
  })

  onBeforeUnmount(() => {
    disposed = true
    mapFlowId += 1
    routeMapFlowId += 1
    invalidateGeocodeContext()
    clearMapObjects()
    clearRouteMapObjects()
  })

  return {
    loading,
    refreshing,
    geoLoading,
    geoError,
    pageError,
    query,
    table,
    expandedVenueIds,
    routesMap,
    routesError,
    routesLoading,
    routeDeleting,
    vDlg,
    venueEditId,
    venueFormError,
    venueSaving,
    vForm,
    rDlg,
    routeFormError,
    routeSaving,
    rForm,
    deleteConfirmOpen,
    deleteConfirmDescription,
    routeMapDlg,
    routeMapRoute,
    routeMapHint,
    routeMapError,
    routeTipsOpen,
    routeTipsTarget,
    routeTipsVenueName,
    lightingSimOpen,
    mapDlg,
    mapTarget,
    mapHint,
    mapError,
    setMapContainer,
    setRouteMapContainer,
    load,
    handleSearch,
    handleClearSearch,
    loadRoutes,
    toggleVenueRoutes,
    setVenueExpanded,
    isVenueExpanded,
    onExpand,
    openVenue,
    onVenueDlgClosed,
    handleVenueDlgOpenChange,
    onVenueAddressInput,
    fillCoordsFromAddress,
    saveVenue,
    openRoute,
    onRouteDlgClosed,
    handleRouteDlgOpenChange,
    hasRoutePath,
    saveRoute,
    requestDeleteRoute,
    confirmDeleteRoute,
    delRoute,
    openMap,
    retryMap,
    cancelMap,
    destroyMap,
    handleMapDlgOpenChange,
    openRouteMap,
    retryRouteMap,
    cancelRouteMap,
    destroyRouteMap,
    handleRouteMapDlgOpenChange,
    openRouteTips,
  }
}
