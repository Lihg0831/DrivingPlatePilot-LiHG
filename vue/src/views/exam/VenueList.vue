<template>
  <div class="space-y-6">
    <WsPageHeader
      title="考场与线路"
      description="浏览合作考场分布、实景路线示意图与高德驾车规划，支持展开查看各考场考试线路详情。"
      :badge="store.isAdmin ? '平台管理' : '考场导览'"
    >
      <template #actions>
        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="open-lighting-sim-btn"
          @click="lightingSimOpen = true"
        >
          <span>🔊 科三模拟灯光盲测</span>
        </Button>

        <Button
          v-if="store.isAdmin"
          type="button"
          size="sm"
          data-testid="venue-add-btn"
          @click="openVenue()"
        >
          <Plus class="size-3.5" aria-hidden="true" />
          <span>新增考场</span>
        </Button>
      </template>
    </WsPageHeader>

    <WsFilterBar>
      <form class="flex flex-wrap items-center gap-2" @submit.prevent="handleSearch">
        <div class="relative w-64 sm:w-80">
          <Search
            class="pointer-events-none absolute top-1/2 left-2.5 size-3.5 -translate-y-1/2 text-muted-foreground"
            aria-hidden="true"
          />
          <Input
            v-model="query.keyword"
            data-testid="venue-search-input"
            aria-label="搜索考场名称或地址"
            placeholder="搜索考场名称或地址..."
            class="h-8 pr-8 pl-8"
          />
          <button
            v-if="query.keyword"
            type="button"
            data-testid="venue-search-clear"
            aria-label="清空搜索条件"
            class="absolute top-1/2 right-2 -translate-y-1/2 rounded-xs p-0.5 text-muted-foreground transition-colors hover:text-foreground cursor-pointer"
            @click="handleClearSearch"
          >
            <X class="size-3.5" aria-hidden="true" />
          </button>
        </div>

        <Button
          type="submit"
          size="sm"
          data-testid="venue-search-submit"
          :disabled="loading"
        >
          查询
        </Button>
      </form>

      <template #actions>
        <div class="flex items-center gap-2 text-xs text-muted-foreground tabular-nums">
          <span>共 {{ table.total }} 个考场</span>
          <Button
            v-if="query.keyword"
            type="button"
            variant="ghost"
            size="sm"
            data-testid="venue-filter-reset"
            :disabled="loading"
            @click="handleClearSearch"
          >
            重置
          </Button>
        </div>
      </template>
    </WsFilterBar>

    <WsErrorBanner
      v-if="pageError"
      :message="pageError"
      :loading="loading"
      test-id="venues-error"
      retry-test-id="retry-venues"
      @retry="load()"
    />

    <WsDataTable
      data-testid="venue-table"
      aria-label="考场与线路列表"
      min-width="680px"
      :loading="loading && table.records.length === 0"
      :empty="!loading && table.records.length === 0"
      empty-title="暂无考场数据"
      empty-description="可尝试调整或清空搜索关键字，管理员可点击右上角「新增考场」维护考场信息。"
    >
      <template #header>
        <TableRow>
          <TableHead class="w-20">线路</TableHead>
          <TableHead v-if="store.isAdmin" class="w-14">ID</TableHead>
          <TableHead class="min-w-32">考场名称</TableHead>
          <TableHead class="min-w-40">地址与区县</TableHead>
          <TableHead class="w-28">电话</TableHead>
          <TableHead v-if="store.isAdmin" class="w-32">坐标</TableHead>
          <TableHead class="w-32 text-right ws-sticky-action">操作</TableHead>
        </TableRow>
      </template>

      <template v-for="row in table.records" :key="row.id">
        <TableRow>
          <TableCell>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 gap-1 px-2 text-xs"
              :data-testid="`toggle-routes-${row.id}`"
              :aria-expanded="isVenueExpanded(row.id)"
              @click="toggleVenueRoutes(row)"
            >
              <ChevronDown v-if="isVenueExpanded(row.id)" class="size-3.5" aria-hidden="true" />
              <ChevronRight v-else class="size-3.5" aria-hidden="true" />
              <span>线路</span>
            </Button>
          </TableCell>
          <TableCell v-if="store.isAdmin" class="font-mono text-xs text-muted-foreground tabular-nums">
            {{ row.id ?? '—' }}
          </TableCell>
          <TableCell class="font-medium text-foreground">
            {{ row.name || '—' }}
          </TableCell>
          <TableCell class="max-w-56 text-muted-foreground" :title="row.address || ''">
            <div class="line-clamp-2 leading-snug">{{ row.address || '—' }}</div>
            <div v-if="row.region" class="mt-0.5 text-[11px] text-muted-foreground/80">{{ row.region }}</div>
          </TableCell>
          <TableCell class="text-xs text-muted-foreground tabular-nums whitespace-nowrap">
            {{ row.phone || '—' }}
          </TableCell>
          <TableCell v-if="store.isAdmin">
            <span
              v-if="row.longitude != null && row.latitude != null"
              class="font-mono text-xs text-foreground tabular-nums"
            >
              {{ fmtCoord(row.longitude) }}, {{ fmtCoord(row.latitude) }}
            </span>
            <span v-else class="text-xs text-muted-foreground">未标注</span>
          </TableCell>
          <TableCell class="text-right ws-sticky-action">
            <div class="inline-flex items-center justify-end gap-1">
              <Button
                type="button"
                variant="ghost"
                size="sm"
                class="h-7 px-2 text-xs text-primary hover:bg-primary/10 hover:text-primary"
                :data-testid="`open-venue-map-${row.id}`"
                @click="openMap(row)"
              >
                <MapPin class="size-3.5" aria-hidden="true" />
                <span>查看地图</span>
              </Button>
              <Button
                v-if="store.isAdmin"
                type="button"
                variant="ghost"
                size="sm"
                class="h-7 px-2 text-xs"
                :data-testid="`edit-venue-${row.id}`"
                @click="openVenue(row)"
              >
                编辑
              </Button>
            </div>
          </TableCell>
        </TableRow>

        <TableRow
          v-if="isVenueExpanded(row.id)"
          :data-testid="`venue-routes-panel-${row.id}`"
          class="bg-muted/25 hover:bg-muted/25"
        >
          <TableCell :colspan="store.isAdmin ? 7 : 5" class="p-0 whitespace-normal">
            <div class="sticky left-0 w-[min(100%,100cqi)] p-4 space-y-3">
              <div class="flex flex-wrap items-center justify-between gap-2">
                <div class="flex items-center gap-2">
                  <Route class="size-4 text-primary" aria-hidden="true" />
                  <span class="text-sm font-medium text-foreground">{{ row.name }} · 考试线路</span>
                  <Badge variant="secondary" class="font-normal tabular-nums">
                    {{ (routesMap[row.id] || []).length }} 条
                  </Badge>
                </div>

                <Button
                  v-if="store.isAdmin"
                  type="button"
                  variant="outline"
                  size="sm"
                  class="h-7 px-2.5 text-xs"
                  :data-testid="`add-route-${row.id}`"
                  @click="openRoute(row)"
                >
                  <Plus class="size-3.5" aria-hidden="true" />
                  <span>添加线路</span>
                </Button>
              </div>

              <WsErrorBanner
                v-if="routesError[row.id]"
                :message="routesError[row.id]"
                :loading="Boolean(routesLoading[row.id])"
                :test-id="`routes-error-${row.id}`"
                :retry-test-id="`retry-routes-${row.id}`"
                @retry="loadRoutes(row.id)"
              />

              <div
                v-if="routesLoading[row.id]"
                :data-testid="`routes-loading-${row.id}`"
                class="flex items-center gap-2 rounded-lg border border-border bg-card px-3 py-2.5 text-xs text-muted-foreground"
              >
                <Loader2 class="size-3.5 animate-spin text-primary" aria-hidden="true" />
                <span>线路加载中…</span>
              </div>

              <div
                v-if="(routesMap[row.id] || []).length > 0"
                class="grid grid-cols-1 gap-3 lg:grid-cols-2"
              >
                <article
                  v-for="r in routesMap[row.id]"
                  :key="r.id"
                  :data-testid="`route-card-${r.id}`"
                  class="flex items-start gap-3 rounded-lg border border-border bg-card p-3 shadow-2xs"
                >
                  <div class="shrink-0">
                    <el-image
                      v-if="r.mapImageUrl"
                      :src="r.mapImageUrl"
                      :preview-src-list="[r.mapImageUrl]"
                      fit="cover"
                      preview-teleported
                      class="h-14 w-22 overflow-hidden rounded-md border border-border"
                    >
                      <template #error>
                        <div class="flex h-full w-full items-center justify-center bg-muted/40 text-[10px] text-muted-foreground">
                          示意图暂不可用
                        </div>
                      </template>
                    </el-image>
                    <div
                      v-else
                      class="flex h-14 w-22 items-center justify-center rounded-md border border-dashed border-border bg-muted/40 text-[11px] text-muted-foreground"
                    >
                      无示意图
                    </div>
                  </div>

                  <div class="min-w-0 flex-1 space-y-1.5">
                    <div class="flex flex-wrap items-center justify-between gap-2">
                      <span class="truncate text-sm font-medium text-foreground">
                        {{ r.routeName || '未命名线路' }}
                      </span>
                      <Badge
                        :variant="hasRoutePath(r) ? 'secondary' : 'outline'"
                        class="text-[11px] font-normal"
                      >
                        {{ hasRoutePath(r) ? '可规划高德路线' : '未配置锚点' }}
                      </Badge>
                    </div>

                    <p
                      class="line-clamp-2 text-xs text-muted-foreground"
                      :title="r.routeDesc || ''"
                    >
                      {{ r.routeDesc || '暂无线路说明' }}
                    </p>

                    <div class="flex flex-wrap items-center gap-1.5 pt-0.5">
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        class="h-7 px-2.5 text-xs"
                        :data-testid="`open-route-map-${r.id}`"
                        :disabled="!hasRoutePath(r)"
                        @click="openRouteMap(r)"
                      >
                        <Navigation class="size-3" aria-hidden="true" />
                        <span>高德路线</span>
                      </Button>

                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        class="h-7 px-2.5 text-xs text-primary border-primary/30 hover:bg-primary/10 hover:text-primary"
                        :data-testid="`open-route-tips-${r.id}`"
                        @click="openRouteTips(row, r)"
                      >
                        <Sparkles class="size-3" aria-hidden="true" />
                        <span>✨ AI 避坑清单</span>
                      </Button>

                      <Button
                        v-if="store.isAdmin"
                        type="button"
                        variant="ghost"
                        size="sm"
                        class="h-7 px-2 text-xs"
                        :data-testid="`edit-route-${r.id}`"
                        @click="openRoute(row, r)"
                      >
                        编辑
                      </Button>

                      <Button
                        v-if="store.isAdmin"
                        type="button"
                        variant="ghost"
                        size="sm"
                        class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10 hover:text-destructive"
                        :data-testid="`delete-route-${r.id}`"
                        :data-loading="String(Boolean(routeDeleting[row.id]?.[r.id]))"
                        :disabled="Boolean(routeDeleting[row.id]?.[r.id])"
                        @click="requestDeleteRoute(r, row.id)"
                      >
                        <Loader2
                          v-if="routeDeleting[row.id]?.[r.id]"
                          class="size-3 animate-spin"
                          aria-hidden="true"
                        />
                        <span>删除</span>
                      </Button>
                    </div>
                  </div>
                </article>
              </div>

              <div
                v-else-if="!routesLoading[row.id] && !routesError[row.id]"
                class="rounded-lg border border-dashed border-border bg-card/60 px-4 py-5 text-center text-xs text-muted-foreground"
              >
                该考场暂无线路记录{{ store.isAdmin ? '，可点击右上角「添加线路」补充。' : '。' }}
              </div>
            </div>
          </TableCell>
        </TableRow>
      </template>

      <template #footer>
        <WsPagination
          v-model:current="query.current"
          :size="query.size"
          :total="table.total"
          :disabled="loading"
          @change="load()"
        />
      </template>
    </WsDataTable>

    <VenueFormDialog
      :open="vDlg"
      :venue-edit-id="venueEditId"
      :form="vForm"
      :saving="venueSaving"
      :form-error="venueFormError"
      :geo-loading="geoLoading"
      :geo-error="geoError"
      @update:open="handleVenueDlgOpenChange"
      @save="saveVenue"
      @geocode="fillCoordsFromAddress"
      @address-input="onVenueAddressInput"
    />

    <RouteFormDialog
      :open="rDlg"
      :form="rForm"
      :saving="routeSaving"
      :form-error="routeFormError"
      @update:open="handleRouteDlgOpenChange"
      @save="saveRoute"
    />

    <VenueMapPreviewDialog
      :open="mapDlg"
      :target="mapTarget"
      :map-hint="mapHint"
      :map-error="mapError"
      :set-container="setMapContainer"
      @update:open="handleMapDlgOpenChange"
      @retry="retryMap"
    />

    <RouteMapDialog
      :open="routeMapDlg"
      :route-item="routeMapRoute"
      :route-map-hint="routeMapHint"
      :route-map-error="routeMapError"
      :set-container="setRouteMapContainer"
      @update:open="handleRouteMapDlgOpenChange"
      @retry="retryRouteMap"
    />

    <WsConfirmDialog
      v-model:open="deleteConfirmOpen"
      title="确认删除线路"
      :description="deleteConfirmDescription"
      confirm-text="确认删除"
      variant="destructive"
      @confirm="confirmDeleteRoute"
    />

    <VenueRouteTipsDrawer
      v-model:open="routeTipsOpen"
      :route="routeTipsTarget"
      :venue-name="routeTipsVenueName"
    />

    <Subject3LightingSimulatorDialog
      v-model:open="lightingSimOpen"
    />
  </div>
</template>

<script setup>
import {
  ChevronDown,
  ChevronRight,
  Loader2,
  MapPin,
  Navigation,
  Plus,
  Route,
  Search,
  Sparkles,
  X,
} from 'lucide-vue-next'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { TableCell, TableHead, TableRow } from '@/components/ui/table'
import {
  WsConfirmDialog,
  WsDataTable,
  WsErrorBanner,
  WsFilterBar,
  WsPageHeader,
  WsPagination,
} from '@/components/workspace'
import VenueFormDialog from '@/components/exam/VenueFormDialog.vue'
import RouteFormDialog from '@/components/exam/RouteFormDialog.vue'
import VenueMapPreviewDialog from '@/components/exam/VenueMapPreviewDialog.vue'
import RouteMapDialog from '@/components/exam/RouteMapDialog.vue'
import VenueRouteTipsDrawer from '@/components/exam/VenueRouteTipsDrawer.vue'
import Subject3LightingSimulatorDialog from '@/components/exam/Subject3LightingSimulatorDialog.vue'
import { fmtCoord, useVenueManagement } from '@/features/exam/useVenueManagement'
import { useUserStore } from '@/stores/user'

defineOptions({ name: 'WsVenueList' })

const store = useUserStore()
const {
  loading,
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
} = useVenueManagement()

defineExpose({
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
  fillCoordsFromAddress,
  saveVenue,
  openRoute,
  onRouteDlgClosed,
  hasRoutePath,
  saveRoute,
  delRoute,
  openMap,
  retryMap,
  cancelMap,
  destroyMap,
  openRouteMap,
  retryRouteMap,
  cancelRouteMap,
  destroyRouteMap,
  table,
  query,
  loading,
  pageError,
  expandedVenueIds,
  routesMap,
  routesLoading,
  routesError,
  routeDeleting,
  vDlg,
  vForm,
  venueEditId,
  venueSaving,
  venueFormError,
  geoLoading,
  geoError,
  rDlg,
  rForm,
  routeSaving,
  routeFormError,
  mapDlg,
  mapTarget,
  mapHint,
  mapError,
  routeMapDlg,
  routeMapRoute,
  routeMapHint,
  routeMapError,
  routeTipsOpen,
  routeTipsTarget,
  routeTipsVenueName,
  lightingSimOpen,
  openRouteTips,
})
</script>
