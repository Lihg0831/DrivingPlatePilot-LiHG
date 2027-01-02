<template>
  <div
    class="ws-root min-h-screen flex bg-[var(--ws-canvas)] text-[var(--ws-ink)] antialiased"
    :class="{ 'is-sidebar-collapsed': effectiveCollapsed, 'is-nav-open': navOpen }"
    :data-ws-theme="theme"
    :data-portal-reveal="portalRevealing ? 'true' : undefined"
    @keydown.esc="handleNavEscape"
  >
    <TooltipProvider :delay-duration="220" :skip-delay-duration="120">
      <a href="#workspace-main" class="ws-skip-link">跳到工作台主内容</a>

      <aside
        id="workspace-navigation"
        class="aside ws-sidebar flex flex-col bg-[var(--ws-sidebar)] border-r border-[var(--ws-border)]/75 select-none"
        :class="{ 'is-open': navOpen, 'is-collapsed': effectiveCollapsed }"
        :inert="mobileNavHidden ? '' : undefined"
        :aria-hidden="mobileNavHidden ? 'true' : undefined"
        aria-label="工作台导航"
      >
        <div class="ws-brand-bar h-14 px-3 flex items-center justify-between gap-2 border-b border-[var(--ws-border)]/70 shrink-0">
          <button
            type="button"
            class="ws-brand-btn flex items-center gap-2.5 min-w-0 rounded-lg px-1.5 py-1.5 text-left transition-colors hover:bg-[var(--ws-surface-muted)] cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-[var(--ws-primary)]"
            :class="effectiveCollapsed ? 'mx-auto justify-center px-1.5' : 'flex-1'"
            aria-label="驾考直通车 · 返回门户首页"
            title="返回门户首页"
            @click="router.push('/')"
          >
            <span
              class="ws-brand-mark size-8 shrink-0 grid place-items-center"
              aria-hidden="true"
            >
              <BrandMark :size="30" />
            </span>
            <span
              v-if="!effectiveCollapsed"
              class="ws-brand-text truncate text-[15px] font-bold tracking-tight text-[var(--ws-ink)]"
            >
              驾考直通车
            </span>
          </button>

          <button
            ref="navCloseRef"
            type="button"
            class="mobile-nav-close items-center justify-center size-8 rounded-lg text-[var(--ws-ink-secondary)] hover:bg-[var(--ws-surface-muted)] hover:text-[var(--ws-ink)] transition-colors cursor-pointer"
            aria-label="关闭工作台导航"
            @click.stop="closeNav"
          >
            <X class="size-4" aria-hidden="true" />
          </button>
        </div>

        <nav class="ws-side-nav flex-1 min-h-0 overflow-y-auto px-2.5 py-3 space-y-4" aria-label="功能导航">
          <div
            v-for="(group, groupIndex) in menuGroups"
            :key="group.label"
            class="ws-nav-group"
            data-testid="sidebar-group"
          >
            <div
              v-if="!effectiveCollapsed"
              data-testid="sidebar-group-label"
              class="ws-nav-group-label px-2.5 pb-1.5 text-[11px] font-semibold tracking-[0.06em] text-[var(--ws-ink-muted)]"
            >
              {{ group.label }}
            </div>
            <Separator
              v-else-if="groupIndex > 0"
              class="my-2 mx-auto w-7 bg-[var(--ws-border)]"
            />

            <div class="space-y-0.5">
              <Tooltip
                v-for="item in group.items"
                :key="item.path"
                :disabled="!effectiveCollapsed"
              >
                <TooltipTrigger as-child>
                  <button
                    type="button"
                    data-testid="menu-item"
                    :data-index="item.path"
                    :aria-current="active === item.path ? 'page' : undefined"
                    class="ws-nav-item group relative w-full flex items-center gap-2.5 rounded-lg text-[13.5px] transition-colors duration-150 cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-[var(--ws-primary)]"
                    :class="[
                      effectiveCollapsed ? 'justify-center px-0 py-2' : 'px-2.5 py-2 text-left',
                      active === item.path
                        ? 'is-active bg-[var(--ws-primary-soft)] text-[var(--ws-primary)] font-semibold'
                        : 'text-[var(--ws-ink-secondary)] font-medium hover:bg-[var(--ws-surface-muted)] hover:text-[var(--ws-ink)]',
                    ]"
                    @click="navigateTo(item.path)"
                    @pointerenter="prewarmRoute(item.path)"
                    @focus="prewarmRoute(item.path)"
                  >
                    <span
                      v-if="active === item.path"
                      class="ws-nav-pill"
                      aria-hidden="true"
                    />
                    <component
                      :is="item.icon"
                      class="ws-nav-icon size-4 shrink-0 transition-colors"
                      :class="active === item.path ? 'text-[var(--ws-primary)]' : 'text-[var(--ws-ink-muted)] group-hover:text-[var(--ws-ink)]'"
                      aria-hidden="true"
                    />
                    <span :class="effectiveCollapsed ? 'sr-only' : 'truncate'">{{ item.title }}</span>
                    <span
                      v-if="item.path === '/app/messages' && chatUnreadBadge > 0"
                      data-testid="sidebar-chat-badge"
                      class="shrink-0 rounded-full bg-red-600 text-white font-bold text-center"
                      :class="effectiveCollapsed
                        ? 'absolute top-1.5 right-2 size-2 p-0'
                        : 'ml-auto min-w-[18px] h-[18px] px-1 text-[10px] leading-[18px]'"
                      :aria-label="`消息中心 ${chatUnreadBadge} 条未读`"
                    >{{ effectiveCollapsed ? '' : (chatUnreadBadge > 99 ? '99+' : chatUnreadBadge) }}</span>
                    <span
                      v-if="hasRunningTask && runningOriginPath === item.path"
                      data-testid="agent-bg-running-dot"
                      class="ws-agent-running-dot"
                      :class="effectiveCollapsed ? 'ws-agent-running-dot--collapsed' : 'ml-auto'"
                      title="后台分析进行中"
                      aria-label="后台分析进行中"
                    />
                  </button>
                </TooltipTrigger>
                <TooltipContent side="right" :side-offset="10">
                  {{ item.title }}
                </TooltipContent>
              </Tooltip>
            </div>
          </div>
        </nav>

        <div class="ws-aside-foot p-2.5 border-t border-[var(--ws-border)]/70 shrink-0">
          <Tooltip :disabled="!effectiveCollapsed">
            <TooltipTrigger as-child>
              <button
                type="button"
                data-testid="workspace-user-card"
                aria-label="查看或编辑个人资料"
                title="点击查看/编辑个人资料"
                class="ws-user-card w-full flex items-center gap-2.5 rounded-lg text-left transition-colors cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-[var(--ws-primary)]"
                :class="effectiveCollapsed
                  ? 'justify-center p-1 hover:bg-[var(--ws-surface-muted)]'
                  : 'px-2.5 py-2 bg-[var(--ws-surface-muted)]/75 border border-[var(--ws-border)]/75 hover:bg-[var(--ws-surface-muted)] hover:border-[var(--ws-primary)]/40'"
                @click="openProfileDialog"
              >
                <Avatar class="size-8 shrink-0 border border-[var(--ws-border)] bg-[var(--ws-surface)]">
                  <AvatarImage v-if="user?.avatar" :src="user.avatar" :alt="userDisplayName" />
                  <AvatarFallback class="bg-[var(--ws-primary-soft)] text-[var(--ws-primary)] font-semibold text-xs">
                    {{ userInitial }}
                  </AvatarFallback>
                </Avatar>
                <div v-if="!effectiveCollapsed" class="min-w-0 flex-1 flex flex-col gap-0.5">
                  <span class="truncate text-[13px] font-medium leading-tight text-[var(--ws-ink)]">
                    {{ userDisplayName }}
                  </span>
                  <span class="inline-flex w-fit items-center rounded px-1.5 py-0.5 text-[11px] font-medium leading-none bg-[var(--ws-surface)] text-[var(--ws-ink-secondary)] border border-[var(--ws-border)]">
                    {{ formatRole(user?.roleCode) }}
                  </span>
                </div>
                <Pencil
                  v-if="!effectiveCollapsed"
                  class="size-3.5 shrink-0 text-[var(--ws-ink-muted)]"
                  aria-hidden="true"
                />
              </button>
            </TooltipTrigger>
            <TooltipContent side="right" :side-offset="10">
              {{ userDisplayName }} · {{ formatRole(user?.roleCode) }}（点击编辑资料）
            </TooltipContent>
          </Tooltip>
        </div>
      </aside>

      <button
        v-if="navOpen"
        type="button"
        class="mobile-nav-overlay"
        aria-label="关闭工作台导航"
        @click="closeNav"
      />

      <div class="ws-inset-shell flex-1 min-w-0 flex flex-col p-2 md:p-2.5">
        <div class="ws-inset-panel relative flex-1 min-w-0 flex flex-col bg-[var(--ws-surface)] rounded-xl border border-[var(--ws-border)] shadow-[0_1px_3px_rgba(9,9,11,0.05)]">
          <header class="ws-header sticky top-0 z-30 h-14 px-4 md:px-6 flex items-center justify-between gap-3 border-b border-[var(--ws-border)] rounded-t-xl">
            <div class="header-leading flex items-center gap-2 min-w-0">
              <button
                ref="navToggleRef"
                type="button"
                class="mobile-nav-toggle items-center justify-center size-8 rounded-lg text-[var(--ws-ink-secondary)] hover:bg-[var(--ws-surface-muted)] hover:text-[var(--ws-ink)] transition-colors cursor-pointer"
                data-testid="mobile-nav-toggle"
                :aria-label="navOpen ? '关闭工作台导航' : '打开工作台导航'"
                :aria-expanded="navOpen"
                aria-controls="workspace-navigation"
                @click="toggleNav"
              >
                <Menu class="size-4" aria-hidden="true" />
              </button>

              <Tooltip>
                <TooltipTrigger as-child>
                  <button
                    type="button"
                    class="ws-collapse-toggle hidden md:inline-flex items-center justify-center size-8 rounded-lg text-[var(--ws-ink-secondary)] hover:bg-[var(--ws-surface-muted)] hover:text-[var(--ws-ink)] transition-colors cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-[var(--ws-primary)]"
                    data-testid="sidebar-collapse-toggle"
                    :aria-label="sidebarCollapsed ? '展开侧边栏' : '收起侧边栏'"
                    :aria-expanded="!sidebarCollapsed"
                    aria-controls="workspace-navigation"
                    @click="toggleSidebarCollapse"
                  >
                    <PanelLeftOpen v-if="sidebarCollapsed" class="size-4" aria-hidden="true" />
                    <PanelLeftClose v-else class="size-4" aria-hidden="true" />
                  </button>
                </TooltipTrigger>
                <TooltipContent side="bottom">
                  {{ sidebarCollapsed ? '展开侧边栏' : '收起侧边栏' }}
                </TooltipContent>
              </Tooltip>

              <Separator orientation="vertical" class="hidden md:block h-4 bg-[var(--ws-border)]" />

              <nav aria-label="当前位置" class="ws-breadcrumb flex items-center gap-1 min-w-0 text-sm">
                <button
                  type="button"
                  data-testid="breadcrumb-home"
                  class="hidden sm:inline-flex items-center rounded-md px-1.5 py-1 text-[var(--ws-ink-muted)] hover:bg-[var(--ws-surface-muted)] hover:text-[var(--ws-ink)] transition-colors cursor-pointer shrink-0 outline-none focus-visible:ring-2 focus-visible:ring-[var(--ws-primary)]"
                  title="返回工作台首页"
                  @click="navigateTo(workspaceHomePath)"
                  @pointerenter="prewarmRoute(workspaceHomePath)"
                >
                  工作台
                </button>
                <template v-if="currentGroup">
                  <ChevronRight class="hidden sm:inline size-3.5 text-[var(--ws-ink-muted)] shrink-0" aria-hidden="true" />
                  <DropdownMenu v-model:open="breadcrumbMenuOpen">
                    <DropdownMenuTrigger as-child>
                      <button
                        type="button"
                        data-testid="breadcrumb-group-trigger"
                        class="hidden sm:inline-flex items-center gap-1 rounded-md border border-[var(--ws-border)]/70 bg-[var(--ws-surface-muted)]/60 px-2 py-0.5 text-[12.5px] text-[var(--ws-ink-secondary)] hover:bg-[var(--ws-surface-muted)] hover:text-[var(--ws-ink)] transition-colors cursor-pointer max-w-[144px] outline-none focus-visible:ring-2 focus-visible:ring-[var(--ws-primary)]"
                        :title="`切换 ${currentGroup} 或其他工作台页面`"
                      >
                        <span class="truncate">{{ currentGroup }}</span>
                        <ChevronDown class="size-3.5 shrink-0 opacity-70" aria-hidden="true" />
                      </button>
                    </DropdownMenuTrigger>
                    <DropdownMenuContent align="start" :side-offset="6" class="w-56 max-h-[70vh]">
                      <template v-for="(group, gIdx) in orderedBreadcrumbGroups" :key="group.label">
                        <DropdownMenuSeparator v-if="gIdx > 0" />
                        <DropdownMenuGroup>
                          <DropdownMenuLabel class="text-[11px] font-semibold text-[var(--ws-ink-muted)]">
                            {{ group.label }}
                          </DropdownMenuLabel>
                          <DropdownMenuItem
                            v-for="item in group.items"
                            :key="item.path"
                            data-testid="breadcrumb-group-item"
                            :data-path="item.path"
                            class="cursor-pointer justify-between"
                            :class="active === item.path ? 'bg-[var(--ws-primary-soft)] text-[var(--ws-primary)] font-semibold' : ''"
                            @select="navigateTo(item.path)"
                            @pointerenter="prewarmRoute(item.path)"
                          >
                            <span class="inline-flex items-center gap-2 min-w-0">
                              <component :is="item.icon" class="size-3.5 shrink-0" aria-hidden="true" />
                              <span class="truncate">{{ item.title }}</span>
                            </span>
                            <Check v-if="active === item.path" class="size-3.5 shrink-0 text-[var(--ws-primary)]" aria-hidden="true" />
                          </DropdownMenuItem>
                        </DropdownMenuGroup>
                      </template>
                    </DropdownMenuContent>
                  </DropdownMenu>
                </template>
                <ChevronRight
                  v-if="currentTitle"
                  class="hidden sm:inline size-3.5 text-[var(--ws-ink-muted)] shrink-0 opacity-60"
                  aria-hidden="true"
                />
                <h1
                  aria-current="page"
                  class="ws-header-title truncate text-[15px] font-semibold tracking-tight text-[var(--ws-ink)] pl-0.5"
                >
                  {{ currentTitle || '工作台' }}
                </h1>
              </nav>
            </div>

            <div class="header-right flex items-center gap-1.5 md:gap-2 shrink-0">
              <Tooltip v-if="user?.roleCode && user.roleCode !== 'ADMIN'">
                <TooltipTrigger as-child>
                  <button
                    type="button"
                    data-testid="workspace-feedback-btn"
                    class="inline-flex items-center justify-center size-8 rounded-lg border border-transparent text-[var(--ws-ink-secondary)] hover:bg-[var(--ws-surface-muted)] hover:text-[var(--ws-ink)] hover:border-[var(--ws-border)] transition-colors cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-[var(--ws-primary)]"
                    aria-label="意见反馈"
                    @click="closeNav(); router.push({ path: '/app/messages', query: { tab: 'feedback' } })"
                  >
                    <LifeBuoy class="size-4" aria-hidden="true" />
                  </button>
                </TooltipTrigger>
                <TooltipContent side="bottom">
                  意见反馈与平台服务通知
                </TooltipContent>
              </Tooltip>

              <Tooltip>
                <TooltipTrigger as-child>
                  <button
                    type="button"
                    data-testid="workspace-chat-btn"
                    class="relative inline-flex items-center justify-center size-8 rounded-lg border border-transparent text-[var(--ws-ink-secondary)] hover:bg-[var(--ws-surface-muted)] hover:text-[var(--ws-ink)] hover:border-[var(--ws-border)] transition-colors cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-[var(--ws-primary)]"
                    :aria-label="chatUnreadBadge > 0 ? `消息中心，${chatUnreadBadge} 条未读` : '消息中心'"
                    @click="navigateTo('/app/messages')"
                  >
                    <MessageSquare class="size-4" aria-hidden="true" />
                    <span
                      v-if="chatUnreadBadge > 0"
                      data-testid="workspace-chat-badge"
                      class="absolute -top-0.5 -right-0.5 min-w-[16px] h-[16px] px-1 rounded-full text-[10px] font-bold leading-[16px] text-center text-white bg-red-600"
                    >
                      {{ chatUnreadBadge > 99 ? '99+' : chatUnreadBadge }}
                    </span>
                  </button>
                </TooltipTrigger>
                <TooltipContent side="bottom">
                  {{ chatUnreadBadge > 0 ? `消息中心（${chatUnreadBadge} 条未读）` : '消息中心' }}
                </TooltipContent>
              </Tooltip>

              <Tooltip>
                <TooltipTrigger as-child>
                  <button
                    type="button"
                    data-testid="workspace-alert-bell"
                    class="relative inline-flex items-center justify-center size-8 rounded-lg border border-transparent text-[var(--ws-ink-secondary)] hover:bg-[var(--ws-surface-muted)] hover:text-[var(--ws-ink)] hover:border-[var(--ws-border)] transition-colors cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-[var(--ws-primary)]"
                    :aria-label="unreadCount > 0 ? `实时预警与提醒，${unreadCount} 条未读` : '实时预警与提醒'"
                    @click="openAlertDrawer"
                  >
                    <Bell class="size-4" aria-hidden="true" />
                    <span
                      v-if="unreadCount > 0"
                      data-testid="workspace-alert-badge"
                      class="absolute -top-0.5 -right-0.5 min-w-[16px] h-[16px] px-1 rounded-full text-[10px] font-bold leading-[16px] text-center text-white"
                      :class="highUnreadCount > 0 ? 'bg-red-600' : 'bg-[var(--ws-primary)]'"
                    >
                      {{ unreadCount > 99 ? '99+' : unreadCount }}
                    </span>
                  </button>
                </TooltipTrigger>
                <TooltipContent side="bottom">
                  {{ unreadCount > 0 ? `实时预警与提醒（${unreadCount} 条未读）` : '实时预警与提醒' }}
                </TooltipContent>
              </Tooltip>

              <Tooltip>
                <TooltipTrigger as-child>
                  <button
                    type="button"
                    data-testid="ws-theme-toggle"
                    class="inline-flex items-center justify-center size-8 rounded-lg border border-transparent text-[var(--ws-ink-secondary)] hover:bg-[var(--ws-surface-muted)] hover:text-[var(--ws-ink)] hover:border-[var(--ws-border)] transition-colors cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-[var(--ws-primary)]"
                    :aria-label="isDark ? '切换到浅色模式' : '切换到深色模式'"
                    :aria-pressed="isDark"
                    @click="toggleTheme($event)"
                  >
                    <Sun v-if="isDark" class="size-4 text-amber-400" aria-hidden="true" />
                    <Moon v-else class="size-4" aria-hidden="true" />
                  </button>
                </TooltipTrigger>
                <TooltipContent side="bottom">
                  {{ isDark ? '切换浅色工作台' : '切换深色工作台' }}
                </TooltipContent>
              </Tooltip>

              <button
                type="button"
                class="inline-flex items-center gap-1.5 rounded-lg px-2.5 py-1.5 text-[13px] font-medium text-[var(--ws-ink-secondary)] hover:bg-[var(--ws-surface-muted)] hover:text-[var(--ws-ink)] transition-colors cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-[var(--ws-primary)]"
                @click="router.push('/')"
              >
                <Home class="size-3.5 hidden sm:inline" aria-hidden="true" />
                <span>门户首页</span>
              </button>

              <Separator orientation="vertical" class="ws-header-sep h-4 bg-[var(--ws-border)]" />

              <span class="nick text-[13px] font-medium text-[var(--ws-ink-secondary)]">
                {{ user?.nickname }}（{{ formatRole(user?.roleCode) }}）
              </span>

              <Separator orientation="vertical" class="ws-header-sep h-4 bg-[var(--ws-border)]" />

              <button
                type="button"
                class="inline-flex items-center gap-1.5 rounded-lg px-2.5 py-1.5 text-[13px] font-medium text-[var(--ws-ink-secondary)] hover:bg-red-500/10 hover:text-[var(--destructive)] transition-colors cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-[var(--ws-primary)]"
                @click="logout"
              >
                <LogOut class="size-3.5 hidden sm:inline" aria-hidden="true" />
                <span>退出</span>
              </button>
            </div>
            <div
              v-if="isNavigating"
              class="ws-route-progress"
              role="progressbar"
              aria-label="页面切换中"
              aria-valuetext="加载中"
            />
          </header>

          <main class="ws-main flex-1 p-4 md:p-6">
            <div
              id="workspace-main"
              ref="mainRegionRef"
              tabindex="-1"
              class="ws-main-region mx-auto max-w-[1400px] outline-none"
              :data-route-transition="routeTransitionName"
            >
              <div
                v-if="deletionCooldown && !deletionBannerDismissed"
                data-testid="workspace-deletion-cooldown-banner"
                role="alert"
                class="mb-4 flex flex-wrap items-center justify-between gap-3 rounded-xl border border-amber-300 bg-amber-50 px-4 py-3 text-xs text-amber-950 dark:border-amber-700/80 dark:bg-amber-950/50 dark:text-amber-100"
              >
                <div class="space-y-0.5">
                  <div class="font-semibold">您的账号正处于注销 7 天冷静期</div>
                  <div class="text-amber-800 dark:text-amber-200/90">
                    冷静期截止时间：{{ deletionCooldown.cooldownUntil || '7 天后' }}，到期后将不可逆匿名化个人数据；在此之前您可随时撤销注销。
                  </div>
                </div>
                <div class="flex flex-wrap items-center gap-2">
                  <button
                    type="button"
                    data-testid="workspace-deletion-cancel-btn"
                    :disabled="cancellingDeletionBanner"
                    class="rounded-lg bg-amber-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-amber-700 disabled:opacity-60 cursor-pointer"
                    @click="handleCancelDeletionFromBanner"
                  >
                    {{ cancellingDeletionBanner ? '撤销中…' : '一键撤销注销' }}
                  </button>
                  <button
                    type="button"
                    data-testid="workspace-deletion-profile-btn"
                    class="rounded-lg border border-amber-400/70 bg-white/80 px-3 py-1.5 text-xs font-medium text-amber-900 hover:bg-white dark:bg-amber-900/40 dark:text-amber-100 cursor-pointer"
                    @click="openProfileDialog"
                  >
                    隐私与合规设置
                  </button>
                  <button
                    type="button"
                    aria-label="暂时收起注销冷静期提醒"
                    class="rounded-md px-2 py-1 text-xs text-amber-700 hover:bg-amber-100 dark:text-amber-200 dark:hover:bg-amber-900/40 cursor-pointer"
                    @click="deletionBannerDismissed = true"
                  >
                    收起
                  </button>
                </div>
              </div>
              <div
                :key="userSessionKey"
                :data-session-key="userSessionKey"
                class="ws-session-boundary"
              >
                <router-view v-slot="{ Component, route: viewRoute }">
                  <Transition :name="routeTransitionName">
                    <KeepAlive :include="KEEP_ALIVE_VIEWS" :max="8">
                      <component
                        :is="Component"
                        v-if="Component && user"
                        :key="viewRoute?.path || route.path"
                      />
                    </KeepAlive>
                  </Transition>
                </router-view>
              </div>
            </div>
          </main>
        </div>
      </div>
    </TooltipProvider>
    <MobileBottomTabBar
      in-workspace
      @open-profile="openProfileDialog"
      @open-workspace-menu="openNav"
      @logout="logout"
    />
    <UserProfileDialog
      v-model:open="profileDialogOpen"
      @update:open="(val) => { if (!val) void loadDeletionCooldownStatus() }"
    />
    <AlertCenterDrawer v-model:open="alertDrawerOpen" />
  </div>
</template>

<script>
export const KEEP_ALIVE_VIEWS = [
  'WsDashboard',
  'WsReportExport',
  'WsSchoolList',
  'WsUserList',
  'WsQuestionList',
  'WsEnrollmentList',
  'WsAppointmentList',
  'WsTrainingList',
  'WsTeachingOps',
  'WsBillingCenter',
  'WsCoachStudents',
  'WsVenueList',
  'WsExamRegistration',
  'WsStudentDriving',
  'WsMockExam',
  'WsMockRecords',
  'WsWrongBook',
  'WsSubject2Simulator',
  'WsRoleAgentWorkspace',
  'WsMessages',
  'WsAgentModelSettings',
  'WsAiFinopsAndEval',
  'WsKnowledgeBase',
  'WsAuditAndModeration',
]
</script>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  Bell,
  BookOpenCheck,
  BookX,
  Building2,
  CalendarClock,
  CarFront,
  Check,
  ChevronDown,
  ChevronRight,
  ClipboardCheck,
  Coins,
  Compass,
  Database,
  FileCheck2,
  FileSpreadsheet,
  GraduationCap,
  History,
  Home,
  LayoutDashboard,
  LifeBuoy,
  LogOut,
  MapPinned,
  Menu,
  MessageSquare,
  Moon,
  PanelLeftClose,
  PanelLeftOpen,
  Pencil,
  Receipt,
  ShieldCheck,
  SlidersHorizontal,
  Sparkles,
  Sun,
  UserCog,
  UserPlus,
  Users,
  Wrench,
  X,
} from 'lucide-vue-next'
import BrandMark from '@/components/BrandMark.vue'
import { Avatar, AvatarFallback, AvatarImage } from '@/components/ui/avatar'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuGroup,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { Separator } from '@/components/ui/separator'
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '@/components/ui/tooltip'
import AlertCenterDrawer from '@/components/workspace/AlertCenterDrawer.vue'
import MobileBottomTabBar from '@/components/mobile/MobileBottomTabBar.vue'
import UserProfileDialog from '@/components/workspace/UserProfileDialog.vue'
import { cancelAccountDeletion, getDeletionStatus } from '@/api/compliance'
import { useAlertCenter } from '@/features/alerts/useAlertCenter'
import { useGlobalAgentRunTracker } from '@/features/agent/useGlobalAgentRunTracker'
import { useWorkspacePortal } from '@/features/portal/useWorkspacePortal'
import { useRoutePrewarm } from '@/features/workspace/useRoutePrewarm'
import { useWorkspaceTheme } from '@/features/workspace/useWorkspaceTheme'
import { appChildRoutes } from '@/router/routes'
import { getActivePinia } from 'pinia'
import { useChatStore } from '@/stores/chat'
import { useUserStore } from '@/stores/user'
import { formatRole } from '@/utils/labelMaps'

const SIDEBAR_COLLAPSED_STORAGE_KEY = 'ydt_ws_sidebar_collapsed'

const ICON_COMPONENTS = {
  LayoutDashboard,
  CarFront,
  Users,
  Sparkles,
  MessageSquare,
  UserPlus,
  CalendarClock,
  ClipboardCheck,
  Coins,
  Wrench,
  Receipt,
  MapPinned,
  FileCheck2,
  GraduationCap,
  Compass,
  History,
  BookX,
  Building2,
  UserCog,
  Database,
  BookOpenCheck,
  SlidersHorizontal,
  FileSpreadsheet,
  ShieldCheck,
}

function readCollapsedPreference() {
  if (typeof window === 'undefined' || !window.localStorage) return false
  try {
    return window.localStorage.getItem(SIDEBAR_COLLAPSED_STORAGE_KEY) === 'true'
  } catch {
    return false
  }
}

function writeCollapsedPreference(collapsed) {
  if (typeof window === 'undefined' || !window.localStorage) return
  try {
    window.localStorage.setItem(SIDEBAR_COLLAPSED_STORAGE_KEY, String(collapsed))
  } catch {
    // Ignore storage errors in private mode
  }
}

function normalizeChildPath(fullPath) {
  const bare = String(fullPath || '').split(/[?#]/)[0].trim().replace(/^\/+|\/+$/g, '')
  if (!bare) return ''
  return bare.startsWith('app/') ? bare.slice(4) : bare
}

function resolveRouteOrderIndex(fullPath) {
  const normalized = normalizeChildPath(fullPath)
  if (!normalized) return -1
  return appChildRoutes.findIndex((item) => item.path === normalized)
}

const route = useRoute()
const router = useRouter()
const store = useUserStore()
const activePinia = getActivePinia()
const chatStore = activePinia ? useChatStore(activePinia) : null
const chatUnreadBadge = computed(() => Number(chatStore?.totalUnreadBadge || 0))
const { theme, isDark, toggleTheme, syncBodyPortal } = useWorkspaceTheme()
const { prewarmRoleRoutes, prewarmRoute } = useRoutePrewarm()
const { consumeRevealFlag } = useWorkspacePortal()
const {
  unreadCount,
  highUnreadCount,
  startAlertConnection,
  stopAlertConnection,
} = useAlertCenter()
const { hasRunningTask, runningOriginPath } = useGlobalAgentRunTracker()

const user = computed(() => store.user)
const userDisplayName = computed(() => user.value?.nickname || user.value?.username || '工作台成员')
const userInitial = computed(() => userDisplayName.value.trim().slice(0, 1) || '用')
const userSessionKey = computed(
  () => `${store.user?.roleCode || 'ANON'}:${store.user?.id || store.user?.username || '0'}`,
)

const navOpen = ref(false)
const breadcrumbMenuOpen = ref(false)
const profileDialogOpen = ref(false)
const alertDrawerOpen = ref(false)
const navToggleRef = ref(null)
const navCloseRef = ref(null)
const mainRegionRef = ref(null)
const sidebarCollapsed = ref(readCollapsedPreference())
const portalRevealing = ref(consumeRevealFlag())
const isNavigating = ref(false)
const routeTransitionName = ref('ws-route-forward')
const deletionCooldown = ref(null)
const deletionBannerDismissed = ref(false)
const cancellingDeletionBanner = ref(false)

async function loadDeletionCooldownStatus() {
  if (!store.token || !store.user?.id || typeof getDeletionStatus !== 'function') {
    deletionCooldown.value = null
    return
  }
  try {
    const res = await getDeletionStatus()
    if (res?.status === 'PENDING_COOLDOWN') {
      deletionCooldown.value = res
      deletionBannerDismissed.value = false
    } else {
      deletionCooldown.value = null
    }
  } catch {
    deletionCooldown.value = null
  }
}

async function handleCancelDeletionFromBanner() {
  if (cancellingDeletionBanner.value || typeof cancelAccountDeletion !== 'function') return
  cancellingDeletionBanner.value = true
  try {
    await cancelAccountDeletion()
    deletionCooldown.value = null
    deletionBannerDismissed.value = false
    ElMessage.success('已撤销账号注销申请，账号恢复正常使用')
  } catch {
    // fallback handled by request interceptor or ignored
  } finally {
    cancellingDeletionBanner.value = false
  }
}

const mobileQuery =
  typeof window !== 'undefined' && typeof window.matchMedia === 'function'
    ? window.matchMedia('(max-width: 900px)')
    : null
const isMobile = ref(Boolean(mobileQuery?.matches))
const mobileNavHidden = computed(() => isMobile.value && !navOpen.value)
const effectiveCollapsed = computed(() => !isMobile.value && sidebarCollapsed.value)

const visibleMenus = computed(() => {
  const roleCode = store.user?.roleCode
  return appChildRoutes
    .filter((item) => item.meta?.title && Array.isArray(item.meta?.roles) && !item.meta?.hidden)
    .filter((item) => item.meta.roles.includes(roleCode))
    .map((item) => ({
      path: `/app/${item.path}`,
      title: item.meta.title,
      group: item.meta.group || '工作台',
      icon: ICON_COMPONENTS[item.meta.icon] || LayoutDashboard,
    }))
})

const menuGroups = computed(() => {
  const groups = []
  const indexByGroup = new Map()
  for (const item of visibleMenus.value) {
    const existingIdx = indexByGroup.get(item.group)
    if (existingIdx === undefined) {
      indexByGroup.set(item.group, groups.length)
      groups.push({ label: item.group, items: [item] })
    } else {
      groups[existingIdx].items.push(item)
    }
  }
  return groups
})

const pendingPath = ref('')
const active = computed(() => pendingPath.value || route.path)
const currentChildRoute = computed(() => {
  const normalized = normalizeChildPath(route.path)
  return appChildRoutes.find((item) => item.path === normalized) || null
})
const currentTitle = computed(() => route.meta?.title || currentChildRoute.value?.meta?.title || '')
const currentGroup = computed(() => route.meta?.group || currentChildRoute.value?.meta?.group || '')
const workspaceHomePath = computed(() => visibleMenus.value[0]?.path || '/app/dashboard')
const orderedBreadcrumbGroups = computed(() => {
  const activeGroupLabel = currentGroup.value
  const current = menuGroups.value.filter((group) => group.label === activeGroupLabel)
  const others = menuGroups.value.filter((group) => group.label !== activeGroupLabel)
  return [...current, ...others]
})

function focusControl(control) {
  const element = control.value?.$el || control.value
  element?.focus?.()
}

async function openNav() {
  navOpen.value = true
  await nextTick()
  focusControl(navCloseRef)
}

async function closeNav({ restoreFocus = true } = {}) {
  if (!navOpen.value) return
  navOpen.value = false
  if (restoreFocus) {
    await nextTick()
    focusControl(navToggleRef)
  }
}

function toggleNav() {
  if (navOpen.value) closeNav()
  else openNav()
}

function toggleSidebarCollapse() {
  sidebarCollapsed.value = !sidebarCollapsed.value
  writeCollapsedPreference(sidebarCollapsed.value)
}

function handleNavEscape(event) {
  if (!navOpen.value) return
  event.preventDefault()
  event.stopPropagation()
  closeNav()
}

function syncMobileViewport(event) {
  isMobile.value = event.matches
  if (!event.matches) closeNav({ restoreFocus: false })
}

function navigateTo(targetPath) {
  breadcrumbMenuOpen.value = false
  if (!targetPath) return
  if (route.path === targetPath) {
    pendingPath.value = ''
    closeNav({ restoreFocus: false })
    return
  }
  pendingPath.value = targetPath
  router.push(targetPath)
}

function updateTransitionDirection(toPath, fromPath) {
  if (!fromPath || toPath === fromPath) return
  const toIdx = resolveRouteOrderIndex(toPath)
  const fromIdx = resolveRouteOrderIndex(fromPath)
  if (toIdx === -1 || fromIdx === -1) {
    routeTransitionName.value = 'ws-route-forward'
    return
  }
  routeTransitionName.value = toIdx >= fromIdx ? 'ws-route-forward' : 'ws-route-backward'
}

let revealTimerId = null
let navProgressTimerId = null
let removeBeforeEach = null
let removeAfterEach = null
let removeOnError = null

function startRouteProgress() {
  if (navProgressTimerId !== null) {
    globalThis.clearTimeout(navProgressTimerId)
  }
  isNavigating.value = true
  navProgressTimerId = globalThis.setTimeout(() => {
    isNavigating.value = false
    navProgressTimerId = null
  }, 6000)
}

function stopRouteProgress() {
  if (navProgressTimerId !== null) {
    globalThis.clearTimeout(navProgressTimerId)
    navProgressTimerId = null
  }
  isNavigating.value = false
}

onMounted(() => {
  syncBodyPortal(true)
  mobileQuery?.addEventListener('change', syncMobileViewport)
  prewarmRoleRoutes(store.user?.roleCode)
  startAlertConnection()
  if (chatStore && store.token) {
    void chatStore.loadConversations().catch(() => {})
    void chatStore.refreshFeedbackUnread().catch(() => {})
    void chatStore.connect().catch(() => {})
  }
  void loadDeletionCooldownStatus()

  if (portalRevealing.value) {
    revealTimerId = globalThis.setTimeout(() => {
      portalRevealing.value = false
      revealTimerId = null
    }, 520)
  }

  if (typeof router.beforeEach === 'function') {
    removeBeforeEach = router.beforeEach((to, from) => {
      updateTransitionDirection(to.path, from.path)
      if (to.fullPath !== from.fullPath) startRouteProgress()
    })
  }
  if (typeof router.afterEach === 'function') {
    removeAfterEach = router.afterEach(() => {
      pendingPath.value = ''
      stopRouteProgress()
    })
  }
  if (typeof router.onError === 'function') {
    removeOnError = router.onError(() => {
      pendingPath.value = ''
      stopRouteProgress()
    })
  }
})

onBeforeUnmount(() => {
  syncBodyPortal(false)
  mobileQuery?.removeEventListener('change', syncMobileViewport)
  stopAlertConnection()
  chatStore?.disconnect()
  if (revealTimerId !== null) {
    globalThis.clearTimeout(revealTimerId)
    revealTimerId = null
  }
  stopRouteProgress()
  removeBeforeEach?.()
  removeAfterEach?.()
  removeOnError?.()
})

watch(
  () => route.path,
  (toPath, fromPath) => {
    pendingPath.value = ''
    updateTransitionDirection(toPath, fromPath)
  },
  { flush: 'sync' },
)

watch(
  () => route.fullPath,
  async () => {
    breadcrumbMenuOpen.value = false
    closeNav({ restoreFocus: false })
    await nextTick()
    if (document.activeElement?.closest?.('[role="dialog"]')) return
    mainRegionRef.value?.focus?.({ preventScroll: true })
  },
)

watch(
  () => store.user?.roleCode,
  (roleCode) => {
    if (roleCode) prewarmRoleRoutes(roleCode)
  },
)

watch(
  () => userSessionKey.value,
  (nextKey, prevKey) => {
    if (nextKey === prevKey) return
    stopAlertConnection()
    if (store.token && store.user?.id) {
      startAlertConnection()
    }
    void loadDeletionCooldownStatus()
    if (chatStore) {
      chatStore.resetAll()
      if (store.token && store.user?.id) {
        void chatStore.loadConversations().catch(() => {})
        void chatStore.refreshFeedbackUnread().catch(() => {})
        void chatStore.connect().catch(() => {})
      }
    }
  },
)

function openAlertDrawer() {
  if (isMobile.value && navOpen.value) {
    closeNav({ restoreFocus: false })
  }
  alertDrawerOpen.value = true
}

function openProfileDialog() {
  if (isMobile.value && navOpen.value) {
    closeNav({ restoreFocus: false })
  }
  profileDialogOpen.value = true
}

async function logout() {
  stopAlertConnection()
  chatStore?.resetAll()
  ElMessage.closeAll?.()
  if (typeof store.logout === 'function') {
    await store.logout()
  } else {
    store.clearAuth()
  }
  router.push({ name: 'Home' })
}
</script>

<style scoped>
.ws-skip-link {
  position: fixed;
  top: -120px;
  left: 16px;
  z-index: 1200;
  padding: 8px 14px;
  border-radius: 8px;
  background: var(--ws-primary);
  color: #ffffff;
  font-size: 13px;
  font-weight: 600;
  transition: top 140ms ease;
}

.ws-skip-link:focus {
  top: 12px;
}

.ws-agent-running-dot {
  width: 8px;
  height: 8px;
  border-radius: 9999px;
  background: var(--ws-primary, #2563eb);
  box-shadow: 0 0 0 0 rgba(37, 99, 235, 0.55);
  animation: wsAgentDotPulse 1.6s ease-out infinite;
  flex-shrink: 0;
}

.ws-agent-running-dot--collapsed {
  position: absolute;
  top: 6px;
  right: 8px;
}

@keyframes wsAgentDotPulse {
  0% {
    box-shadow: 0 0 0 0 rgba(37, 99, 235, 0.55);
  }
  70% {
    box-shadow: 0 0 0 6px rgba(37, 99, 235, 0);
  }
  100% {
    box-shadow: 0 0 0 0 rgba(37, 99, 235, 0);
  }
}

.ws-sidebar {
  width: 248px;
  flex: 0 0 248px;
  transition: width 220ms cubic-bezier(0.22, 1, 0.36, 1),
              flex-basis 220ms cubic-bezier(0.22, 1, 0.36, 1),
              transform 190ms cubic-bezier(0.22, 1, 0.36, 1);
}

.ws-sidebar.is-collapsed {
  width: 68px;
  flex-basis: 68px;
}

.ws-nav-pill {
  position: absolute;
  left: 0;
  top: 7px;
  bottom: 7px;
  width: 3px;
  border-radius: 999px;
  background: var(--ws-primary);
}

.ws-header {
  background: color-mix(in srgb, var(--ws-surface) 86%, transparent);
  backdrop-filter: blur(10px);
}

.ws-inset-panel {
  overflow-x: clip;
}

.ws-route-progress {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 1;
  height: 2px;
  overflow: hidden;
  background: color-mix(in srgb, var(--ws-primary) 18%, transparent);
}

.ws-route-progress::after {
  content: '';
  display: block;
  width: 45%;
  height: 100%;
  background: linear-gradient(90deg, transparent, var(--ws-primary), #60a5fa, transparent);
  animation: ws-progress-sweep 1s cubic-bezier(0.4, 0, 0.2, 1) infinite;
}

@keyframes ws-progress-sweep {
  0% {
    transform: translateX(-110%);
  }
  100% {
    transform: translateX(250%);
  }
}

.mobile-nav-toggle,
.mobile-nav-close,
.mobile-nav-overlay {
  display: none;
}

/* Desktop sticky rail */
@media (min-width: 901px) {
  .ws-sidebar {
    position: sticky;
    top: 0;
    align-self: flex-start;
    height: 100vh;
  }
}

/* Mobile slide-over drawer */
@media (max-width: 900px) {
  .ws-root,
  .ws-inset-shell {
    width: 100%;
    min-width: 0;
  }

  .ws-sidebar {
    position: fixed;
    inset: 0 auto 0 0;
    z-index: 1001;
    width: 248px;
    height: 100dvh;
    transform: translateX(-100%);
    box-shadow: 16px 0 36px rgba(9, 9, 11, 0.28);
  }

  .ws-sidebar.is-open {
    transform: translateX(0);
  }

  .mobile-nav-toggle,
  .mobile-nav-close {
    display: inline-flex;
  }

  .ws-collapse-toggle {
    display: none;
  }

  .mobile-nav-overlay {
    display: block;
    position: fixed;
    inset: 0;
    z-index: 1000;
    padding: 0;
    border: 0;
    background: rgba(9, 9, 11, 0.48);
    backdrop-filter: blur(2px);
  }

  .ws-header-sep,
  .nick {
    display: none;
  }
}

@media (max-width: 768px) {
  .ws-inset-shell {
    padding: 4px;
  }

  .ws-header {
    padding-inline: 10px;
    gap: 6px;
  }

  .ws-header-title {
    font-size: 14px;
  }

  .ws-main {
    padding: 12px 10px;
    min-width: 0;
  }

  #workspace-main {
    padding-bottom: calc(68px + env(safe-area-inset-bottom));
    min-width: 0;
    max-width: 100%;
    overflow-x: clip;
  }
}

/* Directional GPU route transitions (enter-only to avoid out-in blank flashes) */
.ws-route-forward-enter-active,
.ws-route-backward-enter-active {
  transition: opacity 110ms cubic-bezier(0.22, 1, 0.36, 1),
              transform 110ms cubic-bezier(0.22, 1, 0.36, 1);
  will-change: opacity, transform;
}

.ws-route-forward-leave-active,
.ws-route-backward-leave-active {
  display: none;
}

.ws-route-forward-enter-from {
  opacity: 0;
  transform: translateY(5px);
}

.ws-route-backward-enter-from {
  opacity: 0;
  transform: translateY(-5px);
}

/* Staggered cockpit reveal after portal handoff */
.ws-root[data-portal-reveal="true"] .ws-sidebar {
  animation: ws-cockpit-enter 320ms cubic-bezier(0.22, 1, 0.36, 1) both;
}

.ws-root[data-portal-reveal="true"] .ws-header {
  animation: ws-cockpit-enter 320ms 60ms cubic-bezier(0.22, 1, 0.36, 1) both;
}

.ws-root[data-portal-reveal="true"] .ws-main-region {
  animation: ws-cockpit-enter 340ms 110ms cubic-bezier(0.22, 1, 0.36, 1) both;
}

@keyframes ws-cockpit-enter {
  from {
    opacity: 0;
    transform: translateY(8px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@media (prefers-reduced-motion: reduce) {
  .ws-sidebar,
  .ws-route-progress::after,
  .ws-route-forward-enter-active,
  .ws-route-forward-leave-active,
  .ws-route-backward-enter-active,
  .ws-route-backward-leave-active,
  .ws-root[data-portal-reveal="true"] .ws-sidebar,
  .ws-root[data-portal-reveal="true"] .ws-header,
  .ws-root[data-portal-reveal="true"] .ws-main-region {
    animation: none !important;
    transition: none !important;
  }

  .ws-route-forward-enter-from,
  .ws-route-forward-leave-to,
  .ws-route-backward-enter-from,
  .ws-route-backward-leave-to,
  .ws-root[data-portal-reveal="true"] .ws-header,
  .ws-root[data-portal-reveal="true"] .ws-main-region {
    transform: none !important;
  }
}
</style>
