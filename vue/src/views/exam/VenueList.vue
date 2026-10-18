<template>
  <el-card class="ydt-card" shadow="hover">
    <template #header>
      <div class="page-head">
        <div>
          <div class="page-title">考场与线路</div>
        </div>
        <el-button v-if="store.isAdmin" type="primary" @click="openVenue()">新增考场</el-button>
      </div>
    </template>
    <div class="toolbar-row">
      <el-input
        v-model="query.keyword"
        clearable
        placeholder="搜索考场名称或地址"
        class="search-input"
        @clear="load"
        @keyup.enter="load"
      >
        <template #append>
          <el-button @click="load">查询</el-button>
        </template>
      </el-input>
    </div>
    <div v-if="pageError" class="local-error" data-testid="venues-error">
      <span>{{ pageError }}</span>
      <el-button data-testid="retry-venues" size="small" @click="load">重试</el-button>
    </div>
    <el-table :data="table.records" v-loading="loading" border stripe row-key="id" @expand-change="onExpand">
      <el-table-column type="expand">
        <template #default="{ row: venueRow }">
          <div class="routes">
            <div v-if="routesError[venueRow.id]" class="local-error" :data-testid="`routes-error-${venueRow.id}`">
              <span>{{ routesError[venueRow.id] }}</span>
              <el-button
                :data-testid="`retry-routes-${venueRow.id}`"
                size="small"
                :loading="routesLoading[venueRow.id]"
                :disabled="routesLoading[venueRow.id]"
                @click="loadRoutes(venueRow.id)"
              >重试</el-button>
            </div>
            <div v-if="routesLoading[venueRow.id]" class="route-loading" :data-testid="`routes-loading-${venueRow.id}`">线路加载中…</div>
            <el-table :data="routesMap[venueRow.id] || []" size="small" border>
              <el-table-column prop="routeName" label="线路" min-width="100" />
              <el-table-column prop="routeDesc" label="说明" min-width="140" show-overflow-tooltip />
              <el-table-column label="示意图" width="100">
                <template #default="{ row: r }">
                  <el-image v-if="r.mapImageUrl" :src="r.mapImageUrl" style="height: 56px; width: 88px" fit="cover" preview-teleported />
                  <span v-else class="text-muted">—</span>
                </template>
              </el-table-column>
              <el-table-column label="路线地图" width="200">
                <template #default="{ row: r }">
                  <el-button link type="primary" :disabled="!hasRoutePath(r)" @click="openRouteMap(r)">
                    高德路线
                  </el-button>
                </template>
              </el-table-column>
              <el-table-column v-if="store.isAdmin" label="操作" width="200">
                <template #default="{ row: r }">
                  <el-button link type="primary" @click="openRoute(venueRow, r)">编辑</el-button>
                  <el-button
                    link
                    type="danger"
                    :loading="routeDeleting[venueRow.id]?.[r.id]"
                    :disabled="routeDeleting[venueRow.id]?.[r.id]"
                    @click="delRoute(r.id, venueRow.id)"
                  >删除</el-button>
                </template>
              </el-table-column>
            </el-table>
            <el-button v-if="store.isAdmin" class="mt" size="small" @click="openRoute(venueRow)">添加线路</el-button>
          </div>
        </template>
      </el-table-column>
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column prop="name" label="考场名称" min-width="120" />
      <el-table-column prop="address" label="地址" min-width="160" show-overflow-tooltip />
      <el-table-column prop="phone" label="电话" width="120" />
      <el-table-column prop="region" label="区县" width="100" />
      <el-table-column label="坐标" width="120">
        <template #default="{ row }">
          <span v-if="row.longitude != null && row.latitude != null" class="coord">
            {{ fmtCoord(row.longitude) }}, {{ fmtCoord(row.latitude) }}
          </span>
          <span v-else class="text-muted">未标注</span>
        </template>
      </el-table-column>
      <el-table-column label="地图" width="200" fixed="right">
        <template #default="{ row }">
          <el-button type="primary" link @click="openMap(row)">查看地图</el-button>
          <el-button v-if="store.isAdmin" type="primary" link @click="openVenue(row)">编辑</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination
      class="pager"
      background
      layout="prev, pager, next, total"
      :total="table.total"
      v-model:current-page="query.current"
      :page-size="query.size"
      @current-change="load"
    />
    <el-dialog v-model="vDlg" :title="venueEditId ? '编辑考场' : '新增考场'" width="560px" destroy-on-close @close="onVenueDlgClosed">
      <el-form :model="vForm" label-width="96px">
        <el-form-item label="名称"><el-input v-model="vForm.name" /></el-form-item>
        <el-form-item label="地址">
          <el-input v-model="vForm.address" type="textarea" :rows="2" @update:modelValue="onVenueAddressInput" />
        </el-form-item>
        <el-form-item label="坐标">
          <div class="coord-row">
            <el-input-number v-model="vForm.longitude" :precision="6" :step="0.000001" controls-position="right" placeholder="经度" />
            <el-input-number v-model="vForm.latitude" :precision="6" :step="0.000001" controls-position="right" placeholder="纬度" />
            <el-button :loading="geoLoading" @click="fillCoordsFromAddress">按地址解析</el-button>
          </div>
        </el-form-item>
        <el-form-item label="电话"><el-input v-model="vForm.phone" /></el-form-item>
        <el-form-item label="区县"><el-input v-model="vForm.region" /></el-form-item>
        <el-form-item label="备注"><el-input v-model="vForm.remark" type="textarea" /></el-form-item>
      </el-form>
      <div v-if="geoError" class="local-error" data-testid="venue-geocode-error">{{ geoError }}</div>
      <div v-if="venueFormError" class="local-error" data-testid="venue-form-error">{{ venueFormError }}</div>
      <template #footer>
        <el-button @click="vDlg = false">取消</el-button>
        <el-button data-testid="save-venue" type="primary" :loading="venueSaving" :disabled="venueSaving" @click="saveVenue">保存</el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="rDlg" :title="rForm.id ? '编辑线路' : '添加线路'" width="560px" destroy-on-close @close="onRouteDlgClosed">
      <el-form :model="rForm" label-width="108px">
        <el-form-item label="线路名"><el-input v-model="rForm.routeName" /></el-form-item>
        <el-form-item label="示意图URL">
          <el-input v-model="rForm.mapImageUrl" placeholder="可选，静态示意图地址" />
        </el-form-item>
        <el-form-item label="路线坐标JSON">
          <el-input
            v-model="rForm.routePathJson"
            type="textarea"
            :rows="4"
            placeholder="路径规划锚点 [[lng,lat],...]，至少 2 个点；途经点将作为驾车途经点参与规划"
          />
        </el-form-item>
        <el-form-item label="说明"><el-input v-model="rForm.routeDesc" type="textarea" /></el-form-item>
        <el-form-item label="排序"><el-input-number v-model="rForm.sortOrder" /></el-form-item>
      </el-form>
      <div v-if="routeFormError" class="local-error" data-testid="route-form-error">{{ routeFormError }}</div>
      <template #footer>
        <el-button @click="rDlg = false">取消</el-button>
        <el-button data-testid="save-route" type="primary" :loading="routeSaving" :disabled="routeSaving" @click="saveRoute">保存</el-button>
      </template>
    </el-dialog>
    <el-dialog
      v-model="mapDlg"
      :title="mapTarget ? `地图 · ${mapTarget.name}` : '地图'"
      width="min(920px, 96vw)"
      destroy-on-close
      class="map-dialog"
      @close="cancelMap"
      @closed="destroyMap"
    >
      <div ref="mapContainerRef" class="amap-box" />
      <div v-if="mapHint" class="map-hint">
        <span>{{ mapHint }}</span>
        <el-button v-if="mapError" data-testid="retry-venue-map" size="small" @click="retryMap">重试</el-button>
      </div>
    </el-dialog>
    <el-dialog
      v-model="routeMapDlg"
      :title="routeMapRoute ? `路线 · ${routeMapRoute.routeName}` : '路线地图'"
      width="min(920px, 96vw)"
      destroy-on-close
      @close="cancelRouteMap"
      @closed="destroyRouteMap"
    >
      <div ref="routeMapContainerRef" class="amap-box" />
      <div v-if="routeMapHint" class="map-hint">
        <span>{{ routeMapHint }}</span>
        <el-button v-if="routeMapError" data-testid="retry-route-map" size="small" @click="retryRouteMap">重试</el-button>
      </div>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { reactive, ref, onMounted, onBeforeUnmount, nextTick } from 'vue'
import { ElMessage } from 'element-plus'
import {
  venuesPage,
  venueRoutes,
  venueCreate,
  venueUpdate,
  routeCreate,
  routeUpdate,
  routeDelete,
  routePlannedPath,
  venueGeocode,
} from '@/api/biz'
import { useUserStore } from '@/stores/user'
import { loadAmapScript } from '@/utils/amapLoader'

const store = useUserStore()
const loading = ref(false)
const geoLoading = ref(false)
const geoError = ref('')
const pageError = ref('')
const query = reactive({ current: 1, size: 10, keyword: '' })
const table = reactive({ records: [], total: 0 })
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

const routeMapDlg = ref(false)
const routeMapRoute = ref(null)
const routeMapContainerRef = ref(null)
const routeMapHint = ref('')
const routeMapError = ref(false)
let routeMapInstance = null
let routePolyline = null
const routeMarkers = []

const mapDlg = ref(false)
const mapTarget = ref(null)
const mapContainerRef = ref(null)
const mapHint = ref('')
const mapError = ref(false)
let mapInstance = null
let mapMarker = null

let disposed = false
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

function fmtCoord(v) {
  if (v == null || v === '') return '—'
  return Number(v).toFixed(4)
}

async function load() {
  const requestId = ++venueRequestId
  loading.value = true
  pageError.value = ''
  try {
    const res = await venuesPage(query)
    if (!isRequestActive(requestId, venueRequestId)) return
    table.records = res.records
    table.total = res.total
  } catch (error) {
    if (!isRequestActive(requestId, venueRequestId)) return
    pageError.value = messageFromError(error, '考场数据加载失败，请稍后重试')
  } finally {
    if (isRequestActive(requestId, venueRequestId)) loading.value = false
  }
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
    routesMap[venueId] = routes
  } catch (error) {
    if (!isRequestActive(requestId, routeRequestIds[venueId])) return
    routesError[venueId] = messageFromError(error, '线路数据加载失败，请稍后重试')
  } finally {
    if (isRequestActive(requestId, routeRequestIds[venueId])) delete routesLoading[venueId]
  }
}

async function onExpand(row, expandedRows) {
  if (expandedRows.some((r) => r.id === row.id)) {
    await loadRoutes(row.id)
  }
}

function onVenueDlgClosed() {
  venueFormContextId += 1
  venueSaving.value = false
  invalidateGeocodeContext()
  venueEditId.value = null
  venueFormError.value = ''
  geoError.value = ''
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

function invalidateGeocodeContext() {
  geocodeRequestId += 1
  geoLoading.value = false
}

function onVenueAddressInput() {
  invalidateGeocodeContext()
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
    if (isRequestActive(requestId, geocodeRequestId) && contextId === venueFormContextId && vForm.address.trim() === address) geoLoading.value = false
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
    venueSaving.value = false
    ElMessage.success('已保存')
    vDlg.value = false
    void load()
  } catch (error) {
    if (!isRequestActive(requestId, venueSaveRequestId) || contextId !== venueFormContextId) return
    venueFormError.value = messageFromError(error, '考场保存失败，请检查后重试')
  } finally {
    if (isRequestActive(requestId, venueSaveRequestId) && contextId === venueFormContextId) venueSaving.value = false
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

function parseRoutePathJson(routePathJson) {
  if (typeof routePathJson !== 'string' || !routePathJson.trim()) return null
  try {
    const points = JSON.parse(routePathJson)
    if (!Array.isArray(points) || points.length < 2) return null
    if (!points.every((point) => (
      Array.isArray(point)
      && point.length >= 2
      && typeof point[0] === 'number'
      && typeof point[1] === 'number'
      && Number.isFinite(point[0])
      && Number.isFinite(point[1])
    ))) return null
    return points
  } catch {
    return null
  }
}

function hasRoutePath(r) {
  return Boolean(parseRoutePathJson(r?.routePathJson))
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
    routeSaving.value = false
    ElMessage.success('已保存')
    rDlg.value = false
    void loadRoutes(venueId)
  } catch (error) {
    if (!isRequestActive(requestId, routeSaveRequestId) || contextId !== routeFormContextId) return
    routeFormError.value = messageFromError(error, '线路保存失败，请检查后重试')
  } finally {
    if (isRequestActive(requestId, routeSaveRequestId) && contextId === routeFormContextId) routeSaving.value = false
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

    const center = normalized[Math.floor(normalized.length / 2)]
    let createdMap = null
    let createdPolyline = null
    const createdMarkers = []
    try {
      createdMap = new AMap.Map(routeMapContainerRef.value, { zoom: 16, center, viewMode: '2D' })
      if (!createdMap) throw new Error('高德地图实例初始化失败，请重试')
      createdPolyline = new AMap.Polyline({
        path: normalized,
        strokeColor: '#1450aa',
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
      bits.push(plan.distanceMeters >= 1000 ? `约 ${(plan.distanceMeters / 1000).toFixed(1)} km` : `约 ${plan.distanceMeters} m`)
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

onMounted(() => { void load() })
onBeforeUnmount(() => {
  disposed = true
  mapFlowId += 1
  routeMapFlowId += 1
  invalidateGeocodeContext()
  clearMapObjects()
  clearRouteMapObjects()
})
</script>

<style scoped>
.page-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
}
.page-title {
  font-size: 16px;
  font-weight: 600;
  color: var(--ydt-text);
}
.page-desc {
  margin-top: 4px;
  font-size: 13px;
  color: var(--ydt-text-secondary);
  line-height: 1.5;
  max-width: 520px;
}
.toolbar-row {
  margin-bottom: 16px;
}
.search-input {
  max-width: 360px;
}
.routes {
  padding: 12px 24px;
  background: var(--ydt-surface-muted);
  border-radius: 8px;
}
.mt {
  margin-top: 8px;
}
.pager {
  margin-top: 16px;
  justify-content: flex-end;
}
.coord {
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
.text-muted {
  color: var(--ydt-text-muted);
  font-size: 13px;
}
.local-error {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin: 8px 0;
  color: var(--ydt-danger, #c45656);
  font-size: 13px;
}
.coord-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
}
.amap-box {
  width: 100%;
  height: 420px;
  border-radius: 8px;
  overflow: hidden;
  border: 1px solid var(--ydt-border);
}
.map-hint {
  margin-top: 8px;
  font-size: 13px;
  color: var(--ydt-text-secondary);
}
</style>
