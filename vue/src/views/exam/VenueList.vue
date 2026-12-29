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

    <Dialog :open="vDlg" @update:open="handleVenueDlgOpenChange">
      <DialogContent class="max-w-[92vw] sm:max-w-xl max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>{{ venueEditId ? '编辑考场' : '新增考场' }}</DialogTitle>
          <DialogDescription>
            维护考场基础档案、地址与高德地图经纬度坐标，支持按地址一键地理编码。
          </DialogDescription>
        </DialogHeader>

        <form class="space-y-4" @submit.prevent="saveVenue">
          <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div class="space-y-1.5 sm:col-span-2">
              <Label for="venue-name">名称 <span class="text-destructive">*</span></Label>
              <Input
                id="venue-name"
                v-model="vForm.name"
                data-testid="venue-field-name"
                placeholder="请输入考场名称"
              />
            </div>

            <div class="space-y-1.5 sm:col-span-2">
              <Label for="venue-address">地址</Label>
              <Textarea
                id="venue-address"
                v-model="vForm.address"
                rows="2"
                data-testid="venue-field-address"
                placeholder="请输入考场详细地址，填写后可按地址解析坐标"
                @update:model-value="onVenueAddressInput"
              />
            </div>

            <div class="space-y-1.5 sm:col-span-2">
              <div class="flex flex-wrap items-center justify-between gap-2">
                <Label>坐标（经度 / 纬度）</Label>
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  class="h-7 px-2.5 text-xs"
                  data-testid="venue-geocode-btn"
                  :disabled="geoLoading"
                  @click="fillCoordsFromAddress"
                >
                  <Loader2 v-if="geoLoading" class="size-3 animate-spin" aria-hidden="true" />
                  <Compass v-else class="size-3" aria-hidden="true" />
                  <span>{{ geoLoading ? '解析中...' : '按地址解析' }}</span>
                </Button>
              </div>
              <div class="grid grid-cols-1 gap-2 sm:grid-cols-2">
                <Input
                  type="number"
                  step="0.000001"
                  :model-value="vForm.longitude ?? ''"
                  data-testid="venue-field-longitude"
                  aria-label="经度"
                  class="font-mono text-xs tabular-nums sm:text-sm"
                  placeholder="经度，例如 114.305393"
                  @update:model-value="vForm.longitude = parseOptionalNumber($event)"
                />
                <Input
                  type="number"
                  step="0.000001"
                  :model-value="vForm.latitude ?? ''"
                  data-testid="venue-field-latitude"
                  aria-label="纬度"
                  class="font-mono text-xs tabular-nums sm:text-sm"
                  placeholder="纬度，例如 30.593099"
                  @update:model-value="vForm.latitude = parseOptionalNumber($event)"
                />
              </div>
            </div>

            <div class="space-y-1.5">
              <Label for="venue-phone">电话</Label>
              <Input
                id="venue-phone"
                v-model="vForm.phone"
                data-testid="venue-field-phone"
                class="tabular-nums"
                placeholder="考场联系电话"
              />
            </div>

            <div class="space-y-1.5">
              <Label for="venue-region">区县</Label>
              <Input
                id="venue-region"
                v-model="vForm.region"
                data-testid="venue-field-region"
                placeholder="例如：洪山区"
              />
            </div>

            <div class="space-y-1.5 sm:col-span-2">
              <Label for="venue-remark">备注</Label>
              <Textarea
                id="venue-remark"
                v-model="vForm.remark"
                rows="2"
                data-testid="venue-field-remark"
                placeholder="可选，填写考场开放时段或交通提示"
              />
            </div>
          </div>

          <Alert v-if="geoError" variant="destructive" data-testid="venue-geocode-error">
            <AlertCircle class="size-4" aria-hidden="true" />
            <AlertTitle>地址解析失败</AlertTitle>
            <AlertDescription>{{ geoError }}</AlertDescription>
          </Alert>

          <Alert v-if="venueFormError" variant="destructive" data-testid="venue-form-error">
            <AlertCircle class="size-4" aria-hidden="true" />
            <AlertTitle>保存失败</AlertTitle>
            <AlertDescription>{{ venueFormError }}</AlertDescription>
          </Alert>

          <DialogFooter>
            <Button
              type="button"
              variant="outline"
              data-testid="close-venue-dialog"
              @click="handleVenueDlgOpenChange(false)"
            >
              取消
            </Button>
            <Button
              type="submit"
              data-testid="save-venue"
              :data-loading="String(venueSaving)"
              :disabled="venueSaving"
            >
              <Loader2 v-if="venueSaving" class="size-4 animate-spin" aria-hidden="true" />
              <span>保存</span>
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>

    <Dialog :open="rDlg" @update:open="handleRouteDlgOpenChange">
      <DialogContent class="max-w-[92vw] sm:max-w-xl max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>{{ rForm.id ? '编辑线路' : '添加线路' }}</DialogTitle>
          <DialogDescription>
            配置考试线路名称、示意图地址及高德路径规划锚点坐标数组。
          </DialogDescription>
        </DialogHeader>

        <form class="space-y-4" @submit.prevent="saveRoute">
          <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div class="space-y-1.5">
              <Label for="route-name">线路名 <span class="text-destructive">*</span></Label>
              <Input
                id="route-name"
                v-model="rForm.routeName"
                data-testid="route-field-name"
                placeholder="例如：科目三 1 号线"
              />
            </div>

            <div class="space-y-1.5">
              <Label for="route-sort">排序</Label>
              <Input
                id="route-sort"
                type="number"
                :model-value="rForm.sortOrder"
                data-testid="route-field-sortOrder"
                class="tabular-nums"
                @update:model-value="rForm.sortOrder = parseSortOrder($event)"
              />
            </div>

            <div class="space-y-1.5 sm:col-span-2">
              <Label for="route-map-image">示意图 URL</Label>
              <Input
                id="route-map-image"
                v-model="rForm.mapImageUrl"
                data-testid="route-field-mapImageUrl"
                placeholder="可选，静态示意图地址"
              />
              <MediaUploadField
                scope="VENUE_MAP"
                :model-value="rForm.mapImageUrl || ''"
                accept="image/jpeg,image/png,image/webp"
                :max-size-mb="5"
                compact
                label="上传线路示意图"
                hint="支持 JPG/PNG/WEBP，不超过 5 MB"
                test-id-prefix="route-map-upload"
                @update:model-value="(url) => (rForm.mapImageUrl = url || '')"
              />
            </div>

            <div class="space-y-1.5 sm:col-span-2">
              <Label for="route-path-json">路线坐标 JSON</Label>
              <Textarea
                id="route-path-json"
                v-model="rForm.routePathJson"
                rows="4"
                data-testid="route-field-routePathJson"
                class="font-mono text-xs"
                placeholder="路径规划锚点 [[lng,lat],...]，至少 2 个点；途经点将作为驾车途经点参与规划"
              />
            </div>

            <div class="space-y-1.5 sm:col-span-2">
              <Label for="route-desc">说明</Label>
              <Textarea
                id="route-desc"
                v-model="rForm.routeDesc"
                rows="2"
                data-testid="route-field-routeDesc"
                placeholder="可选，记录关键考点、掉头或加减档路段提示"
              />
            </div>
          </div>

          <Alert v-if="routeFormError" variant="destructive" data-testid="route-form-error">
            <AlertCircle class="size-4" aria-hidden="true" />
            <AlertTitle>校验或保存失败</AlertTitle>
            <AlertDescription>{{ routeFormError }}</AlertDescription>
          </Alert>

          <DialogFooter>
            <Button
              type="button"
              variant="outline"
              data-testid="close-route-dialog"
              @click="handleRouteDlgOpenChange(false)"
            >
              取消
            </Button>
            <Button
              type="submit"
              data-testid="save-route"
              :data-loading="String(routeSaving)"
              :disabled="routeSaving"
            >
              <Loader2 v-if="routeSaving" class="size-4 animate-spin" aria-hidden="true" />
              <span>保存</span>
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>

    <Dialog :open="mapDlg" @update:open="handleMapDlgOpenChange">
      <DialogContent class="max-w-[92vw] sm:max-w-4xl max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>{{ mapTarget ? `地图 · ${mapTarget.name}` : '地图' }}</DialogTitle>
          <DialogDescription>
            {{ mapTarget?.address || '查看考场在地图上的位置标注与周边路网。' }}
          </DialogDescription>
        </DialogHeader>

        <div class="space-y-3">
          <div
            ref="mapContainerRef"
            class="h-[360px] w-full overflow-hidden rounded-lg border border-border bg-muted/40 sm:h-[440px]"
          />

          <div
            v-if="mapTarget"
            data-testid="venue-map-info-bar"
            class="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border bg-muted/35 px-3.5 py-2.5 text-xs"
          >
            <div class="min-w-0 space-y-0.5">
              <p class="font-medium text-foreground">{{ mapTarget.address || mapTarget.name }}</p>
              <p v-if="mapTarget.longitude != null && mapTarget.latitude != null" class="font-mono text-[11px] text-muted-foreground tabular-nums">
                坐标：{{ fmtCoord(mapTarget.longitude) }}, {{ fmtCoord(mapTarget.latitude) }}
              </p>
            </div>
            <a
              v-if="mapTarget.longitude != null && mapTarget.latitude != null"
              :href="`https://uri.amap.com/marker?position=${encodeURIComponent(`${mapTarget.longitude},${mapTarget.latitude}`)}&name=${encodeURIComponent(mapTarget.name || '考场')}`"
              target="_blank"
              rel="noopener noreferrer"
              class="inline-flex items-center gap-1 rounded-md border border-primary/30 bg-primary/10 px-2.5 py-1 text-xs font-medium text-primary hover:bg-primary/15 shrink-0"
            >
              在高德地图中打开导航 ↗
            </a>
          </div>

          <WsErrorBanner
            v-if="mapError && mapHint"
            :message="mapHint"
            test-id="venue-map-error"
            retry-test-id="retry-venue-map"
            @retry="retryMap"
          />

          <div
            v-else-if="mapHint"
            class="flex items-center gap-2 rounded-lg border border-border bg-muted/30 px-3 py-2 text-xs text-muted-foreground"
          >
            <Loader2 class="size-3.5 animate-spin text-primary" aria-hidden="true" />
            <span>{{ mapHint }}</span>
          </div>
        </div>

        <DialogFooter>
          <Button
            type="button"
            variant="outline"
            data-testid="close-venue-map-dialog"
            @click="handleMapDlgOpenChange(false)"
          >
            关闭
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>

    <Dialog :open="routeMapDlg" @update:open="handleRouteMapDlgOpenChange">
      <DialogContent class="max-w-[92vw] sm:max-w-4xl max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>{{ routeMapRoute ? `路线 · ${routeMapRoute.routeName}` : '路线地图' }}</DialogTitle>
          <DialogDescription>
            {{ routeMapRoute?.routeDesc || '基于高德路径规划渲染考试起终点与行驶轨迹。' }}
          </DialogDescription>
        </DialogHeader>

        <div class="space-y-3">
          <div
            ref="routeMapContainerRef"
            class="h-[360px] w-full overflow-hidden rounded-lg border border-border bg-muted/40 sm:h-[440px]"
          />

          <WsErrorBanner
            v-if="routeMapError && routeMapHint"
            :message="routeMapHint"
            test-id="route-map-error"
            retry-test-id="retry-route-map"
            @retry="retryRouteMap"
          />

          <div
            v-else-if="routeMapHint"
            class="flex items-center gap-2 rounded-lg border border-border bg-muted/30 px-3 py-2 text-xs text-muted-foreground"
          >
            <Route class="size-3.5 text-primary" aria-hidden="true" />
            <span>{{ routeMapHint }}</span>
          </div>
        </div>

        <DialogFooter>
          <Button
            type="button"
            variant="outline"
            data-testid="close-route-map-dialog"
            @click="handleRouteMapDlgOpenChange(false)"
          >
            关闭
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>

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
import { computed, nextTick, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref } from 'vue'
import {
  AlertCircle,
  ChevronDown,
  ChevronRight,
  Compass,
  Loader2,
  MapPin,
  Navigation,
  Plus,
  Route,
  Search,
  Sparkles,
  X,
} from 'lucide-vue-next'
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
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { TableCell, TableHead, TableRow } from '@/components/ui/table'
import { Textarea } from '@/components/ui/textarea'
import {
  WsConfirmDialog,
  WsDataTable,
  WsErrorBanner,
  WsFilterBar,
  WsPageHeader,
  WsPagination,
} from '@/components/workspace'
import { useUserStore } from '@/stores/user'
import { loadAmapScript } from '@/utils/amapLoader'
import VenueRouteTipsDrawer from '@/components/exam/VenueRouteTipsDrawer.vue'
import Subject3LightingSimulatorDialog from '@/components/exam/Subject3LightingSimulatorDialog.vue'
import MediaUploadField from '@/components/common/MediaUploadField.vue'

defineOptions({ name: 'WsVenueList' })

const store = useUserStore()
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

function openRouteTips(venue, route) {
  routeTipsVenueName.value = venue?.name || ''
  routeTipsTarget.value = route || null
  routeTipsOpen.value = true
}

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

function parseOptionalNumber(raw) {
  if (raw === '' || raw === null || raw === undefined) return undefined
  const num = Number(raw)
  return Number.isFinite(num) ? num : undefined
}

function parseSortOrder(raw) {
  if (raw === '' || raw === null || raw === undefined) return 0
  const num = Number(raw)
  return Number.isFinite(num) ? Math.trunc(num) : 0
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

function parseRoutePathJson(routePathJson) {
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
