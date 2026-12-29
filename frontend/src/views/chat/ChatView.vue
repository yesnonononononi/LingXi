
<template>
  <div :class="['lx-chat-shell relative flex h-dvh w-full overflow-hidden font-sans', displayIsDark ? 'text-lx-primary-soft dark' : 'text-lx-primary light']">

    <!-- 全局纯净背景层：已抽成可被插件替换的独立组件，明暗由 tokens.css 的变量自行切换 -->
    <ChatBackground />

    <!-- 条带表面：标题栏那 36px 全宽只有这**一层**玻璃（同一 --lx-surface-sidebar 令牌 + 同一条虚化）。
         位置放在各列**之下**（z-0）：有整列表面的列（侧栏、右侧面板）自己铺到窗口顶，
         没表面的列（主对话列）就让它露出来。
         侧面含义：各列的整列表面一律从条带下沿起铺（.lx-titlebar-offset-top），禁止盖进条带——
         一旦叠出第二层玻璃，侧栏的右缘就会变成一条横穿顶栏的线。
         pointer-events-none，拖动与点击照旧交给 DesktopTitleBar 和下面各列。 -->
    <div
      data-slot="titlebar-band"
      class="pointer-events-none absolute inset-x-0 top-0 z-0 lx-titlebar-band bg-lx-surface-sidebar"
      :style="{
        backdropFilter: 'var(--lx-material-chrome-backdrop, blur(4px))',
        WebkitBackdropFilter: 'var(--lx-material-chrome-backdrop, blur(4px))',
      }"
      aria-hidden="true"
    />

    <!-- 顶栏：横跨整个窗口的窗口 chrome 条（折叠按钮 + 新建会话 + 应用菜单）。它只放控件，**不自铺表面**——
         条带的底色已由条带那层改为完全透明（顶栏只是一行浮在画布上的控件），顶栏再刷一道就多一层。
         折叠按钮钉在最左；侧栏收起时它右侧多出一颗新建会话，菜单随之后移，始终不会被挤掉。 -->
    <ChatTopBar
      :isCollapsed="isSidebarCollapsed"
      @toggleCollapse="toggleSidebar"
      @newSession="startNewSession"
      @openSettings="handleOpenSettings"
      @openSettingsTab="handleOpenSettingsTab"
      @toggleTheme="handleToggleTheme"
    />


    <Sidebar
      :sessions="localSessions"
      :activeSessionId="localActiveId"
      :activeSubSessionId="isSubPanelOpen && !previewPanelVisible ? activeViewingSubSessionId : null"
      :workspaces="localWorkspaces"
      :workspacesLoading="!initialListsSettled"
      :activeWorkspaceId="localActiveWorkspaceId"
      :isCollapsed="isSidebarCollapsed"
      :isDark="displayIsDark"
      @slideChange="sidebarSliding = $event"
      @selectSession="handleSidebarSessionSelect"
      @selectSearchResult="(hit, q) => void handleSelectSearchResult(hit, q)"
      @clearSearchMatch="handleClearSearchMatch"
      @newSession="startNewSession"
      @deleteSession="handleDeleteSession"
      @deleteSessions="handleDeleteSessions"
      @renameSession="handleRenameSession"
      @togglePin="handleTogglePin"
      @splitSession="handleSplitSession"
      :splitSessionIds="splitPaneSessionIds"
      @selectWorkspace="handleSelectWorkspace"
      @newWorkspace="handleOpenNewWorkspace"
      @deleteWorkspace="handleDeleteWorkspace"
      @openSettings="handleOpenSettings"
      @openSettingsTab="handleOpenSettingsTab"
      @openModels="handleOpenModels"
      @toggleTheme="handleToggleTheme"
      @openScheduledTasks="isScheduledTasksModalOpen = true"
    />

    <!-- 主对话聊天视窗区域 (包含左侧根会话区域 + 右侧子会话面板) -->
    <div class="relative z-10 flex-1 min-w-0 flex h-full overflow-hidden">

      <!-- 左侧：根会话工作区 (包含消息列表与底部输入框，被右侧子代理面板向左挤压)
           本列没有表面，条带里露出的是聊天页那层全宽条带表面；内容退到条带下方（lx-titlebar-inset）。
           外层负责弹性占位与溢出裁切，内层画布在预览最大化遮盖期间锁定当前宽度，避免列宽缩向 0px 时文本重排弄丢滚动高度。 -->
      <div class="relative flex-1 min-w-0 h-full overflow-hidden">
      <!-- 内凹圆角：条带与侧栏同色后，两者在聊天列左上角拼成硬直角。这里补一块同色小方块，
           用径向遮罩只留贴角那道月牙，侧栏色的边界就从直角变成圆弧，也就是内容区的圆角。
           方向不能反：给四分之一圆色块（rounded-br）是把侧栏色凸进内容区，看着就是个尖角。
           位置跟聊天列走（left:0 = 侧栏右缘），侧栏收起时不画。 -->
      <div
        v-if="!isSidebarCollapsed"
        data-slot="chat-column-corner-cove"
        class="pointer-events-none absolute left-0 top-[var(--lx-titlebar-height,0px)] z-30 h-3 w-3 bg-lx-surface-sidebar"
        :style="{
          backdropFilter: 'var(--lx-material-chrome-backdrop, blur(4px))',
          WebkitBackdropFilter: 'var(--lx-material-chrome-backdrop, blur(4px))',
          maskImage: 'radial-gradient(circle at 100% 100%, transparent 12px, #000 12px)',
          WebkitMaskImage: 'radial-gradient(circle at 100% 100%, transparent 12px, #000 12px)',
        }"
        aria-hidden="true"
      />
      <!-- 分屏容器：按行叠放。向右 = 并进当前最后一行，向下 = 另起一行；分屏数量不设上限。 -->
      <div class="flex h-full w-full flex-col overflow-hidden">
      <!-- 首行：主分屏 + 「向右」拆出来的分屏 -->
      <div class="flex min-h-0 min-w-0 flex-1">
      <div
        ref="mainPaneRef"
        class="relative h-full flex flex-col overflow-hidden lx-titlebar-inset"
        :class="lockedChatWidth > 0 ? 'shrink-0' : 'min-w-0 flex-1'"
        :style="lockedChatWidth > 0 ? { width: `${lockedChatWidth}px` } : undefined"
      >
        <!-- 左上角系统通知卡片栈（绝对定位，不占流内高度，横条与消息区不会因它跳动）。
             卡片仅支持手动关闭，并按队列上限淘汰旧卡；容器限高限宽并支持内部滚动，防止多卡叠加撑爆页面 DOM。
             容器自身不吃点击（pointer-events-none），只有卡片吃，避免挡住底下的标题与入口。 -->
        <div
          v-if="contextFacts.cards.value.length || scheduledNotifications.cards.value.length"
          class="pointer-events-none absolute left-3 top-[calc(var(--lx-titlebar-height,0px)+0.5rem)] z-30 flex max-h-[calc(100%-var(--lx-titlebar-height,0px)-1rem)] max-w-[calc(100%-1.5rem)] flex-col gap-2 overflow-y-auto overflow-x-hidden overscroll-contain"
          data-testid="context-fact-stack"
        >
          <ContextEventCard
            v-for="card in contextFacts.cards.value"
            :key="card.id"
            :card="card"
            class="pointer-events-auto"
            @dismiss="handleDismissContextFact"
          />
          <ScheduledTaskNoticeCard
            v-for="card in scheduledNotifications.cards.value"
            :key="card.id"
            :card="card"
            class="pointer-events-auto"
            @dismiss="scheduledNotifications.dismiss"
            @openSession="handleOpenScheduledSession"
          />
        </div>

        <!-- 顶部横条：左会话名、右预览类入口。整条在流内占高，不再盖在消息上；
             入口挂在本列内，右缘就不会跑到子代理面板头上（那会盖住面板头部的「收起」）。
             横条**常驻**：预览面板开合只改右侧列宽，横条若跟着消失/出现，消息区高度会跳 44px。
             有文件标签时出现「文件预览」，页面预览入口始终在（零文件标签也能进）。 -->
        <SlotOutlet
          name="conversation.header.bar"
          kind="single"
          :owner="{ sessionId: currentActiveSession?.id, title: headerSessionName, isDark: displayIsDark }"
        >
        <header
          data-testid="chat-header-bar"
          data-slot="chat-header-bar"
          class="shrink-0 flex h-11 items-center justify-between gap-3 px-4"
        >
          <div class="flex min-w-0 flex-1 items-center gap-2.5">
            <div class="flex min-w-0 items-center gap-2" :class="isHeaderTitleEditing ? 'flex-1' : ''">
              <!-- 项目名：草稿会话（draft_key 非空）时它就是项目切换下拉的触发器（带下拉箭头、无底色）；
                   已转正的会话只读展示项目名，不提供切换入口。 -->
              <template v-if="headerProjectName || canChangeWorkspace">
                <ProjectDropdown
                  v-if="canChangeWorkspace"
                  :label="headerProjectName || t('chat.project.noProject')"
                  :workspaces="localWorkspaces"
                  :selectedWorkspaceId="activeWorkspace?.id ?? null"
                  :isDark="displayIsDark"
                  @selectWorkspace="handleSelectWorkspace"
                  @newProject="handleOpenNewWorkspace"
                />
                <span
                  v-else
                  data-testid="chat-project-name"
                  class="max-w-[180px] shrink-0 truncate text-sm font-medium text-lx-primary select-none"
                  :title="headerProjectName"
                >{{ headerProjectName }}</span>
                <span
                  class="shrink-0 text-sm text-lx-muted/70 select-none"
                  aria-hidden="true"
                >/</span>
              </template>
              <!-- 会话标题：双击就地重命名（Enter / 失焦提交，Esc 取消），只有已入库会话可改 -->
              <LxInput
                v-if="isHeaderTitleEditing"
                ref="headerTitleInputRef"
                v-model="headerTitleDraft"
                data-testid="chat-title-input"
                variant="plain"
                size="lg"
                class="min-w-0 flex-1 px-0.5 font-medium"
                @blur="commitHeaderTitleRename"
                @keydown="handleHeaderTitleKeydown"
              />
              <!-- 会话标题：双击就地重命名（Enter / 失焦提交，Esc 取消），只有已入库会话可改。
                   超长时不直接截断：跑马灯跟侧栏会话行同一套（静止态仍是省略号），
                   名字后端允许到 50 code point，单行省略看不全就只能靠 hover 气泡读了。 -->
              <h1
                v-else
                data-testid="chat-title"
                :class="['min-w-0 text-sm font-medium', canRenameHeaderTitle ? 'cursor-text' : '']"
                :title="headerTitleTooltip"
                @dblclick="startHeaderTitleRename"
              >
                <LxMarqueeText :text="headerSessionName" class="w-fit max-w-full" />
              </h1>
            </div>
            <!-- 当前执行累计计时器：仅在执行中展示，结束后隐藏；无呼吸点，等宽数字防抖动 -->
            <span
              v-if="!isHeaderTitleEditing && executionElapsedText"
              data-testid="chat-execution-timer"
              data-slot="chat-execution-timer"
              class="inline-flex h-[22px] shrink-0 items-center gap-1 rounded-md bg-lx-surface px-[7px] text-xs leading-none text-lx-secondary tabular-nums select-none dark:bg-lx-surface-elevated"
              :aria-label="executionElapsedText"
            >
              <svg class="h-3 w-3 shrink-0 opacity-75" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.6" d="M12 8v4l3 3m6-3a9 9 0 11-18 0 9 9 0 0118 0z" />
              </svg>
              <span>{{ executionElapsedText }}</span>
            </span>
          </div>
          <div class="flex shrink-0 items-center gap-0.5">
            <!-- 侧栏搜索命中的会话内消息定位条：仅当前会话存在搜索命中时展示，位于改动清单左侧。 -->
            <div
              v-if="searchNav && String(currentActiveSession?.id ?? '') === searchNav.sessionId"
              data-testid="chat-search-nav"
              class="mr-1 inline-flex items-center gap-0.5 rounded-lg border border-lx-border-subtle bg-lx-surface-sunken/80 px-1.5 py-0.5 text-xs text-lx-secondary dark:bg-lx-surface-elevated/90"
            >
              <span
                data-testid="chat-search-nav-count"
                :data-not-found="searchNav.notFound ? 'true' : undefined"
                :class="[
                  'px-1 font-mono text-[11px] tabular-nums select-none',
                  searchNav.notFound ? 'text-lx-warning' : ''
                ]"
                :title="searchNav.locating
                  ? t('chat.sidebar.searchNavLocating')
                  : (searchNav.notFound ? t('chat.sidebar.searchNavNotFound') : undefined)"
              >
                {{ searchNav.currentIndex + 1 }}/{{ searchNav.matchedMessageIds.length }}
              </span>
              <button
                type="button"
                data-testid="chat-search-nav-prev"
                :disabled="searchNav.matchedMessageIds.length <= 1 || searchNav.locating"
                :title="t('chat.sidebar.searchNavPrev')"
                :aria-label="t('chat.sidebar.searchNavPrev')"
                :class="[
                  'inline-flex h-5 w-5 items-center justify-center rounded transition-colors',
                  searchNav.matchedMessageIds.length <= 1 || searchNav.locating
                    ? 'opacity-35 cursor-not-allowed text-lx-faint'
                    : 'cursor-pointer text-lx-tertiary hover:bg-lx-surface-active/80 hover:text-lx-primary dark:hover:bg-lx-surface-hover'
                ]"
                @click="handleSearchNavPrev"
              >
                <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M18 15l-6-6-6 6" />
                </svg>
              </button>
              <button
                type="button"
                data-testid="chat-search-nav-next"
                :disabled="searchNav.matchedMessageIds.length <= 1 || searchNav.locating"
                :title="t('chat.sidebar.searchNavNext')"
                :aria-label="t('chat.sidebar.searchNavNext')"
                :class="[
                  'inline-flex h-5 w-5 items-center justify-center rounded transition-colors',
                  searchNav.matchedMessageIds.length <= 1 || searchNav.locating
                    ? 'opacity-35 cursor-not-allowed text-lx-faint'
                    : 'cursor-pointer text-lx-tertiary hover:bg-lx-surface-active/80 hover:text-lx-primary dark:hover:bg-lx-surface-hover'
                ]"
                @click="handleSearchNavNext"
              >
                <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 9l6 6 6-6" />
                </svg>
              </button>
              <button
                type="button"
                data-testid="chat-search-nav-close"
                :title="t('chat.sidebar.searchNavClose')"
                :aria-label="t('chat.sidebar.searchNavClose')"
                class="inline-flex h-5 w-5 items-center justify-center rounded text-lx-faint transition-colors cursor-pointer hover:bg-lx-surface-active/80 hover:text-lx-primary dark:hover:bg-lx-surface-hover"
                @click="handleClearSearchMatch"
              >
                <svg class="h-3 w-3" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
                </svg>
              </button>
            </div>
            <!-- 侧栏对话与定时任务没有顶栏按钮：两者都是「打开一个面板」的一次性动作，
                 统一收进输入栏的快捷指令（/side-chat、/scheduled-tasks），顶栏只留常驻的改动清单、用量审计与预览开关。 -->
            <!-- 改动清单入口：执行途中也能看本轮净改动（面板只在展开时查一次数据）。
                 与用量审计同一个浮层锚点，两个面板互斥，由 toggleChangeList / toggleTokenAudit 统一控制。 -->
            <button
              v-if="currentActiveSession?.id != null"
              type="button"
              data-testid="file-change-panel-entry"
              :aria-label="t('chat.changeList.open')"
              :title="t('chat.changeList.open')"
              :aria-expanded="isChangeListOpen"
              class="inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg text-xs font-medium transition-colors cursor-pointer"
              :class="isChangeListOpen ? 'bg-lx-surface-active/80 dark:bg-lx-surface-elevated text-lx-primary' : 'text-lx-tertiary hover:text-lx-primary dark:hover:text-lx-primary-soft hover:bg-lx-surface-sunken/90 dark:hover:bg-lx-surface-elevated/90'"
              @click="toggleChangeList"
            >
              <svg class="w-3.5 h-3.5 opacity-75" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M6 3h8l4 4v14H6z" />
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M14 3v4h4M9.5 12h5M9.5 16h3" />
              </svg>
              <span>{{ t('chat.changeList.title') }}</span>
            </button>
            <!-- 用量审计入口：与预览开关并排。面板是绝对定位抽屉，故入口始终留在入口行里，
                 收起后由它重新打开（面板自带的「收起」按钮只负责关）。 -->
            <button
              v-if="currentActiveSession?.id != null"
              type="button"
              data-testid="token-audit-entry"
              :aria-label="t('chat.tokenAudit.open')"
              :title="t('chat.tokenAudit.open')"
              :aria-expanded="isTokenAuditOpen"
              class="inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg text-xs font-medium transition-colors cursor-pointer"
              :class="isTokenAuditOpen ? 'bg-lx-surface-active/80 dark:bg-lx-surface-elevated text-lx-primary' : 'text-lx-tertiary hover:text-lx-primary dark:hover:text-lx-primary-soft hover:bg-lx-surface-sunken/90 dark:hover:bg-lx-surface-elevated/90'"
              @click="toggleTokenAudit"
            >
              <svg class="w-3.5 h-3.5 opacity-75" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M10.5 6a7.5 7.5 0 1 0 7.5 7.5h-7.5V6Z" />
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M13.5 10.5H21A7.5 7.5 0 0 0 13.5 3v7.5Z" />
              </svg>
              <span>{{ t('chat.tokenAudit.title') }}</span>
            </button>
            <button
              type="button"
              data-testid="chat-preview-toggle"
              :aria-label="t('filePreview.togglePanel')"
              :title="togglePreviewPanelTitle"
              :aria-pressed="previewPanelVisible"
              :class="[
                'inline-flex items-center justify-center w-8 h-8 rounded-lg transition-colors cursor-pointer',
                previewPanelVisible
                  ? 'bg-lx-surface-active/80 text-lx-primary dark:bg-lx-surface-elevated dark:text-lx-primary-soft'
                  : 'text-lx-tertiary hover:text-lx-primary dark:hover:text-lx-primary-soft hover:bg-lx-surface-sunken/90 dark:hover:bg-lx-surface-elevated/90'
              ]"
              @click="togglePreviewPanel"
            >
              <svg class="w-4 h-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
                <rect x="3" y="4" width="18" height="16" rx="3" />
                <line x1="15" y1="4" x2="15" y2="20" />
              </svg>
            </button>
          </div>
        </header>
        </SlotOutlet>

        <!-- 用量审计浮动面板：贴在消息区容器内做绝对定位（与顶部横条同一坐标系），
              偏移 = 标题栏条带 + 3rem，正好落在横条下方不盖住入口；高度由容器剩余空间约束，内部自行滚动。 -->
        <TokenAuditPanel
          v-if="currentActiveSession?.id != null"
          v-model:open="isTokenAuditOpen"
          :sessionId="currentActiveSession.id"
          :executing="currentActiveSession.runStatus === 'RUNNING'"
        />

        <!-- 改动清单浮动面板：与用量审计同一坐标系（标题栏条带下沿），执行中也能读。
             轮次取末轮（末轮正在跑时就是当前执行）；数据在展开、轮次切换、每次文件编辑落盘与
             执行收尾时按需回查，不看就没有这笔开销。 -->
        <TurnFileChangePanel
          v-if="currentActiveSession?.id != null"
          v-model:open="isChangeListOpen"
          :turnId="lastTurnId"
          :sessionId="currentActiveSession.id"
          :editRevision="lastTurnFileEditCount"
          :executing="currentActiveSession.runStatus === 'RUNNING'"
        />

        <!-- 初始化数据加载失败：可见失败态（区别于「确实为空」，避免后端宕机时静默显示为空） -->
        <div
          v-if="initLoadError"
          :class="['px-4 py-2 border-b shrink-0 flex items-center text-xs', displayIsDark ? 'bg-lx-danger/40 border-lx-danger/60 text-lx-danger' : 'bg-lx-danger-soft border-lx-danger-soft text-lx-danger']"
        >
          <span>{{ initLoadError }}</span>
        </div>

        <!-- 会话详情加载失败：可见失败态 + 重试 -->
        <div
          v-if="sessionLoadError"
          :class="['px-4 py-2 border-b shrink-0 flex items-center justify-between gap-2 text-xs', displayIsDark ? 'bg-lx-danger/40 border-lx-danger/60 text-lx-danger' : 'bg-lx-danger-soft border-lx-danger-soft text-lx-danger']"
        >
          <span>{{ sessionLoadError }}</span>
          <button
            type="button"
                        @click="handleRetrySessionLoad"
            :class="['px-2.5 py-1 rounded-lg border text-xs font-medium transition cursor-pointer shrink-0', displayIsDark ? 'border-lx-danger text-lx-danger hover:bg-lx-danger/30' : 'border-lx-danger-soft text-lx-danger hover:bg-lx-danger-soft']"
          >
            {{ t('common.retry') }}
          </button>
        </div>

        <!-- 消息区与悬浮吸底控制容器 -->
        <div
          class="relative flex-1 min-w-0 flex flex-col overflow-hidden transition-all duration-700 ease-[cubic-bezier(0.16,1,0.3,1)]"
          :style="{
            flex: hasMessages ? '1 1 0%' : '0 0 0px',
            opacity: hasMessages ? 1 : 0,
            pointerEvents: hasMessages ? 'auto' : 'none'
          }"
        >
          <ChatMessageList
            ref="messagesContainerRef"
            :messages="displayedMessages"
            :turnMap="messageTurnMap"
            :sessionId="currentActiveSession?.id"
            :subSessions="teamSubSessions"
            :isDark="displayIsDark"
            :isSending="isSending"
            :allowResend="executionControls.canResend.value"
            :resendDisabledReason="isExternalAgent ? t('chat.controls.externalResendUnsupported') : undefined"
            :isExternalAgent="isExternalAgent"
            :externalForkSupported="externalForkSupported"
            :isLoading="isLoadingCurrentSession"
            :historyLoadError="historyLoadError"
            :hasMore="!isLoadingCurrentSession && !!currentActiveSession?.hasMoreMessages"
            :isLoadingMore="isLoadingMoreHistory"
            :lastAssistantIndex="lastAssistantIndex"
            :dockPendingInteractionCards="true"
            :followBottom="shouldAutoScroll"
            @load="handleLoadMoreHistory"
            @retryHistoryLoad="handleRetryLoadMoreHistory"
            @scroll="handleMessagesScroll"
            @wheel.passive="handleMessagesWheel"
            @touchstart.passive="handleTouchStart"
            @touchmove.passive="handleTouchMove"
            @selectSubSession="handleSelectSubSessionOption"
            @resendUnsent="handleResendUnsent"
            @editResend="executionControls.edit"
            @branch="handleBranchSession"
          />

          <!-- 消息区右侧极简刻度轨道（会话内完整用户提问历史滚动分页与定位） -->
          <UserMessageHistoryRail
            :sessionId="currentActiveSession?.id"
            :hasMessages="hasMessages && !isLoadingCurrentSession"
            :userMessageRevision="userMessageRevision"
            :activeMessageId="highlightedMessageId"
            @selectMessage="handleJumpToUserMessage"
            @closeHighlight="handleClearOutlineHighlight"
          />

          <!-- 悬浮“回到底部” / “新内容” 提示按钮 -->
          <transition
            enter-active-class="transition-all duration-200 ease-out"
            enter-from-class="opacity-0 translate-y-3 scale-95"
            enter-to-class="opacity-100 translate-y-0 scale-100"
            leave-active-class="transition-all duration-150 ease-in"
            leave-from-class="opacity-100 translate-y-0 scale-100"
            leave-to-class="opacity-0 translate-y-3 scale-95"
          >
            <div
              v-if="!isNearBottom && hasMessages"
              class="absolute bottom-4 right-6 z-20 pointer-events-auto"
            >
              <button
                type="button"
                @click="handleScrollToBottomClick"
                :class="[
                  'flex items-center gap-2 px-3 py-1.5 rounded-full text-xs font-medium shadow-lg border backdrop-blur-md cursor-pointer transition-all hover:scale-105 active:scale-95 select-none',
                  displayIsDark
                    ? 'bg-lx-surface/90 border-lx-border-subtle text-lx-secondary hover:bg-lx-surface-elevated shadow-lx-2 hover:text-lx-primary'
                    : 'bg-lx-surface-hover border-lx-accent-soft/80 text-lx-accent hover:bg-lx-accent-soft/80 shadow-lx-1'
                ]"
                :title="t('chat.message.backToBottom')"
              >
                <span class="flex items-center justify-center shrink-0 text-lx-muted dark:text-lx-tertiary">
                  <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2.2" d="M19 9l-7 7-7-7" />
                  </svg>
                </span>
                <span class="leading-none">{{ t('chat.message.backToBottom') }}</span>
              </button>
            </div>
          </transition>
        </div>

        <!-- 顶部弹性占位（空会话时占 flex-1，与底部弹性占位对称，将中央内容推至绝对正中心；有消息时平滑缩为 0） -->
        <div
          class="transition-all duration-700 ease-[cubic-bezier(0.16,1,0.3,1)] overflow-hidden"
          :style="{
            flex: hasMessages ? '0 0 0px' : '1 1 0%'
          }"
        ></div>

        <!-- 中心聚合交互区：Hero 标题与大圆角输入框 -->
        <div class="w-full shrink-0 z-10 flex flex-col items-center">

          <div
            class="transition-all duration-500 ease-[cubic-bezier(0.16,1,0.3,1)] overflow-hidden flex flex-col items-center"
            :style="{
              maxHeight: hasMessages ? '0px' : '80px',
              opacity: hasMessages ? 0 : 1,
              transform: hasMessages ? 'translateY(-16px)' : 'translateY(0)',
              marginBottom: hasMessages ? '0px' : '28px'
            }"
          >
            <SlotOutlet
              name="conversation.welcome.view"
              kind="single"
              :owner="{ isDark: displayIsDark }"
            >
              <WelcomeView
                :isDark="displayIsDark"
                @selectPrompt="handleSelectPrompt"
              />
            </SlotOutlet>
          </div>

          <SessionConnectionNotice :state="streamHealthState" @reconnect="handleReconnectStream" />
          <TaskProgressDock :background="backgroundTasks" :checklist="checklist" :isDark="displayIsDark"
            :subAgents="availableSubSessionItems"
            :activeSubSessionId="isSubPanelOpen && !previewPanelVisible ? activeViewingSubSessionId : null"
            :executing="currentActiveSession?.runStatus === 'RUNNING'" background-output="preview"
            @openTask="handleOpenTaskPreview" @selectSubSession="handleSelectSubSessionFromDock" />
          <Transition name="pending-queue">
            <div
              v-if="pendingQueue.snapshot.value?.entries.length || pendingQueue.placeholder.value"
              class="pending-queue-dock w-full max-w-lx-chat mx-auto px-4 mb-2.5"
              data-testid="pending-chat-queue"
            >
              <SlotOutlet
                name="taskProgress.pendingQueuePanel"
                kind="single"
                :owner="{ pendingQueue, isDark: displayIsDark }"
              >
                <PendingChatQueuePanel
                  :pending-queue="pendingQueue"
                  :session-id="currentActiveSession?.id"
                  :is-dark="displayIsDark"
                  @edit="handlePendingEdit"
                  @restore="handlePendingRestore"
                />
              </SlotOutlet>
            </div>
          </Transition>
          <PendingInteractionDock
            :entries="dockedPendingInteractions.entries"
            :tool-calls="dockedPendingInteractions.toolCalls"
            :session-id="currentActiveSession?.id"
            :is-dark="displayIsDark"
          />
          <div
            class="w-full transition-all duration-700 ease-[cubic-bezier(0.16,1,0.3,1)]"
            :style="{
              paddingBottom: hasMessages ? '16px' : '0px'
            }"
          >
            <div
              v-if="editingPending"
              data-testid="pending-edit-banner"
              class="mx-auto mb-2 flex w-full max-w-lx-chat flex-wrap items-center justify-between gap-2 rounded-xl border px-4 py-1.5 text-xs"
              :class="displayIsDark
                ? 'border-lx-warning/25 bg-lx-warning/10 text-lx-warning'
                : 'border-lx-warning-soft/70 bg-lx-warning-soft text-lx-warning'"
            >
              <div class="flex min-w-0 flex-wrap items-center gap-1.5">
                <span class="min-w-0 truncate">{{ t('chat.pending.editing') }}</span>
                <button
                  v-for="doc in editingPending.docs"
                  :key="doc.id"
                  type="button"
                  data-testid="pending-edit-doc-chip"
                  class="inline-flex max-w-[160px] items-center gap-1 rounded-md border border-current/30 px-1.5 py-0.5 text-[11px] hover:opacity-80 cursor-pointer"
                  :title="t('chat.input.fileMentionRemoveNamed', { name: doc.name })"
                  @click="removeEditingPendingDoc(doc.id)"
                >
                  <span class="truncate">{{ doc.name }}</span>
                  <span aria-hidden="true">×</span>
                </button>
              </div>
              <button
                type="button"
                data-testid="pending-edit-cancel"
                class="shrink-0 cursor-pointer rounded-md px-2 py-0.5 font-medium hover:underline"
                @click="cancelQueuedEdit"
              >{{ t('chat.pending.cancelEdit') }}</button>
            </div>
            <ChatInputArea
              ref="inputAreaRef"
              :isSending="isSending"
              :isCompacting="isCompacting"
              :pausedActions="pausedActions"
              :pauseControl="pauseControl"
              :uploadDraftImage="uploadDraftImage"
              :deleteDraftImage="deleteDraftImage"
              :uploadAttachment="uploadDraftAttachment"
              :queueMessage="canQueueMessage ? handleQueueMessage : undefined"
              :updateQueuedMessage="editingPending ? handleUpdateQueuedMessage : undefined"
              :editingQueued="!!editingPending"
              :isDark="displayIsDark"
              :contextUsage="contextUsageIndicator"
              :models="localModels"
              :selectedModelId="selectedModelId"
              :defaultModelId="userConfig.modelId ?? null"
              :accessMode="accessMode"
              :envType="envType"
              :branchState="activeWorkspaceBranchState"
              :canChangeBranch="canChangeWorkspace"
              :reasoningEffort="reasoningEffort"
              :reasoningEffortPending="reasoningEffortPending"
              :contextWindow="contextWindow"
              :contextWindowPending="contextWindowPending"
              :hasActiveSession="!!localActiveId"
              :sessionId="localActiveId"
              :selectedWorkspaceId="localActiveWorkspaceId"
              :selectedTeamId="selectedTeamId"
              :bindingLocked="bindingLocked"
              :sessionIsDraft="currentActiveSession?.isDraft === true"
              :selectedAgentId="selectedAgentId"
              :prediction="instructionPrediction"
              :activeGoal="activeGoal"
              @sendMessage="handleSendMessage"
              @compactContext="handleCompactContext"
              @setGoal="handleSetGoal"
              @clearGoal="handleClearGoal"
              @stopGeneration="handleStopGeneration"
              @updateModel="handleUpdateModel"
              @updateReasoningEffort="handleUpdateReasoningEffort"
              @updateContextWindow="handleUpdateContextWindow"
              @updateTeam="handleUpdateTeam"
              @updateAgent="handleUpdateAgent"
              @applyPrediction="clearInstructionPrediction"
              @updateDraftEmpty="draftEmpty = $event"
              @updateExternalAgent="isExternalAgent = $event"
              @updateExternalForkSupported="externalForkSupported = $event"
              @inputBlur="saveDraftNow"
              @openModelEditor="handleOpenModelEditor"
              @openTeamModal="handleOpenTeamModal"
              @clearCurrentSession="handleClearCurrentSession"
              @exportSession="handleExportSession"
              @openSettings="handleOpenSettings"
              @openSettingsTab="handleOpenSettingsTab"
              @updateAccessMode="handleUpdateAccessMode"
              @openBranchMenu="handleOpenBranchMenu"
              @selectBranch="handleSelectBranch"
              @toggleWorktree="handleToggleWorktree"
              @createBranch="handleCreateBranch"
              @deleteBranch="handleDeleteBranch"
              @openSideChat="handleToggleSideChatFromInput"
              @openScheduledTasks="isScheduledTasksModalOpen = true"
            />
          </div>
        </div>

        <!-- 底部弹性占位（空会话时占 flex-1，使中央组绝对垂直居中；有消息时平滑收缩至 0，驱动输入框下沉） -->
        <div
          class="transition-all duration-700 ease-[cubic-bezier(0.16,1,0.3,1)] overflow-hidden"
          :style="{
            flex: hasMessages ? '0 0 0px' : '1.15 1 0%'
          }"
        ></div>

          </div>

          <ChatSplitPane
            v-for="pane in mainRowPanes"
            :key="pane.id"
            v-bind="splitPaneBindings(pane)"
            :titlebarInset="true"
            class="border-l border-lx-border-subtle"
          />
        </div>

        <!-- 下方各行：每行由一条「向下」分屏起头，行内后续「向右」分屏并排。
             行用稳定 id 作用 key：关掉其中一行时其它行不换父节点，分屏不会被卸载重建。 -->
        <div
          v-for="row in splitRows"
          :key="row.id"
          class="flex min-h-0 min-w-0 flex-1 border-t border-lx-border-subtle"
        >
          <ChatSplitPane
            v-for="(pane, paneIndex) in row.panes"
            :key="pane.id"
            v-bind="splitPaneBindings(pane)"
            :titlebarInset="false"
            :class="paneIndex > 0 ? 'border-l border-lx-border-subtle' : ''"
          />
        </div>
      </div>
      </div>

      <FilePreviewPanel
        v-if="panelMounted"
        :visible="previewPanelVisible"
        :layoutSliding="sidebarSliding"
        :layoutCollapsed="isSidebarCollapsed"
        :default-maximized="true"
        :tabs="fileTabs"
        :activeId="activeFileId"
        :unifiedTabs="unifiedTabs"
        :activeTabKey="activeTabKey"
        :planTabs="planTabs"
        :taskTabs="taskTabs"
        :taskFeed="backgroundTasks"
        :sessionId="localActiveId"
        :workspaceDir="activeWorkspaceDir"
        :ensureSession="ensurePreviewSession"
        :isDark="displayIsDark"
        :treeVisible="fileTreeOpen"
        @activate="activeFileId = $event"
        @closeTab="closeFileTab"
        @activateTab="activateTab"
        @closeUnifiedTab="closeUnifiedTab"
        @createNewTab="createNewTab"
        @newTabAction="handleNewTabAction"
        @toggleTree="toggleFileTree"
        @close="closePreviewPanel"
        @refresh="refreshFile"
        @openEdit="openFilePreviewInPanel"
        @open="runFileAction('open')"
        @reveal="runFileAction('reveal')"
        @sendToChat="handlePreviewSendToChat"
        @lineReviewAccepted="handleLineReviewAccepted"
        @coverChange="handlePreviewCoverChange"
      />

      <!-- 右侧：侧栏聊天（独立根的旁路对话，自带事件流与输入区；与主会话并行不互相打断） -->
      <SideChatPanel
        v-if="sideChatSourceId"
        :sourceSessionId="sideChatSourceId"
        :sourceTitle="sideChatSourceTitle"
        :sourceIsSubSession="sideChatSourceIsSubSession"
        :isDark="displayIsDark"
        @close="sideChatSourceId = null"
        @openSettings="handleOpenSettings"
        @openSettingsTab="handleOpenSettingsTab"
        @openModelEditor="handleOpenModelEditor"
        @openScheduledTasks="() => { isScheduledTasksModalOpen = true; }"
      />

      <!-- 右侧：子 Agent 会话轨迹和标签面板 -->
      <SubAgentSidePanel
        v-if="availableSubSessionItems.length > 0 && !previewPanelVisible"
        :items="availableSubSessionItems"
        :activeSubId="activeViewingSubSessionId"
        :activeSubSession="activeViewingSubSessionVO"
        :taskProgress="subTaskProgress"
        :subMessages="activeSubSessionMessages"
        :turnMap="activeSubSessionTurnMap"
        :isLoadingMessages="isLoadingSubMessages"
        :messagesError="subMessagesError"
        :hasMoreSubMessages="hasMoreSubMessages"
        :isLoadingMoreSubMessages="isLoadingMoreSubMessages"
        :streamHealthState="streamHealthState"
        @reconnect="handleReconnectStream"
        :isDark="displayIsDark"
        :isOpen="isSubPanelOpen"
        @selectOption="handleSelectSubSessionOption"
        @toggleOpen="isSubPanelOpen = !isSubPanelOpen"
        @retryMessages="handleRetrySubSessionMessages"
        @loadMoreMessages="handleLoadMoreSubSessionHistory"
        @openSideChat="handleToggleSideChatFromSubSession"
      />

    </div>

    <!-- 设置悬浮框（Teleport 到 body，避免被 overflow/层叠上下文裁剪） -->
    <ChatResendDialog
      :open="!!executionControls.editTarget.value" v-model="executionControls.draft.value"
      :busy="executionControls.resending.value"
      :sessionId="executionControls.editSessionId.value ?? ''"
      :attachments="executionControls.editTarget.value?.attachments ?? []"
      @cancel="executionControls.cancelEdit" @submit="executionControls.resend"
    />
    <Teleport to="body">
      <SettingsModal
        v-if="isSettingsOpen"
        :isDark="displayIsDark"
        :initialTab="settingsInitialTab"
        @close="handleCloseSettings"
        @toggleTheme="handleToggleTheme"
        @clearSessions="handleClearSessions"
        @modelUpdated="handleModelUpdated"
      />

      <!-- 新建/编辑工作空间弹窗 -->
      <SlotOutlet
        name="conversation.workspace.modal"
        kind="single"
        :owner="{ isOpen: isWorkspaceModalOpen, isDark: displayIsDark }"
      >
        <WorkspaceModal
          :isOpen="isWorkspaceModalOpen"
          :isDark="displayIsDark"
          @close="isWorkspaceModalOpen = false"
          @save="handleSaveWorkspace"
        />
      </SlotOutlet>

      <!-- 新建/编辑团队弹窗 -->
      <TeamModal
        :isOpen="isTeamModalOpen"
        :isDark="displayIsDark"
        :models="localModels"
        @close="isTeamModalOpen = false"
        @created="handleTeamCreated"
      />

      <!-- 子代理会话独立轨迹详情抽屉 -->
      <SubSessionDetailDrawer
        :isOpen="isSubSessionDetailOpen"
        :subSession="selectedSubSessionForDetail"
        :taskProgress="subTaskProgress"
        :streamHealthState="streamHealthState"
        @reconnect="handleReconnectStream"
        :isDark="displayIsDark"
        @close="isSubSessionDetailOpen = false"
      />

      <!-- 内置浏览器 Show with Agent 交互弹窗 -->
      <ShowWithAgentModal
        :open="showWithAgentOpen"
        :payload="showWithAgentPayload"
        @close="showWithAgentOpen = false"
        @send="handleShowWithAgentSend"
        @insert="handleShowWithAgentInsert"
      />

      <!-- 定时任务管理与会话审计弹窗 -->
      <ScheduledTasksModal
        :isOpen="isScheduledTasksModalOpen"
        :isDark="displayIsDark"
        :models="localModels"
        :workspaces="localWorkspaces"
        :deleteSession="handleDeleteSession"
        @close="isScheduledTasksModalOpen = false"
        @openSession="handleOpenScheduledSession"
        @sessionsRemoved="handleSessionsRemoved"
      />
    </Teleport>

  </div>
</template>

<script setup lang="ts">
import type {Component} from 'vue';
import {computed, inject, onBeforeUnmount, onMounted, provide, ref, shallowReactive, watch} from 'vue';
import {t} from '../../i18n';
import {useFilePreview} from '../../composables/useFilePreview';
import {registerPageMenu} from '../../composables/useContextMenu';
import {toast} from '../../composables/useToast';
import type {PageMenuCommand} from '../../utils/contextMenu';
import {reloadPage} from '../../utils/platform';
import {configureAskAiContext} from '../../composables/useAskAi';
import {useProjectPagePreview} from '../../composables/useProjectPagePreview';
import {useUnifiedPreviewTabs} from '../../composables/useUnifiedPreviewTabs';
import {type TextEditable, useInlineRename} from '../../composables/useInlineRename';
import {DEFAULT_WINDOW_TITLE, resolveWindowTitle} from '../../utils/windowTitle';
import {loadShortcutBindings, useGlobalShortcuts, useShortcuts} from '../../composables/useShortcuts';
import {pluginSlots, runSessionChangeHooks, runTurnFinishedHooks} from '../../plugins/pluginHost';
import {provideChatInputFocus} from '../../composables/useChatInputFocus';
import {FILE_PREVIEW_KEY} from '../../types/filePreview';
import type {ShowWithAgentPayload} from '../../types/projectPagePreview';
import {PROJECT_PAGE_PREVIEW_KEY} from '../../types/projectPagePreview';
import {PLAN_PREVIEW_KEY} from '../../types/previewPanel';
import type {UnifiedPreviewTab} from '../../types/previewPanel';
import ShowWithAgentModal, {type ShowWithAgentSubmitData} from '../../components/chat/ShowWithAgentModal.vue';
import {composeMessageWithDocuments} from '../../utils/pastedDocument';
import {dispatchBrowserHudAction, selectBrowserOverlayPayload} from './browserOverlaySync';
import {ANSWER_CHOICES_KEY, DECIDE_TOOL_CALL_KEY} from '../../types/toolDecision';
import {CHAT_MESSAGE_SLOTS_KEY} from '../../types/chatMessageSlots';
import {INTERACTION_CARD_SLOTS_KEY} from '../../types/interactionCardSlots';
import ApprovalCard from '../../components/chat/ApprovalCard.vue';
import PlanCard from '../../components/chat/PlanCard.vue';
import ChoiceQuestionGroup from '../../components/chat/ChoiceQuestionGroup.vue';
import MessageBodyDefault from '../../components/chat/MessageBodyDefault.vue';
import UserMessageHistoryRail from '../../components/chat/UserMessageHistoryRail.vue';
import ChatBackground from '../../components/chat/ChatBackground.vue';
import TokenBackground from '../../components/background/TokenBackground.vue';
import ImageBackground from '../../components/background/ImageBackground.vue';
import {BACKGROUND_SLOTS_KEY} from '../../types/backgroundSlots';
import {useBackgroundPreference} from '../../composables/useBackgroundPreference';
import MessageActionsBar from '../../components/chat/MessageActionsBar.vue';
import {CHAT_INPUT_SLOTS_KEY} from '../../types/chatInputSlots';
import ChatInputContextUsage from '../../components/chat/ChatInputContextUsage.vue';
import ChatInputModelSelector from '../../components/chat/ChatInputModelSelector.vue';
import ChatInputSendButton from '../../components/chat/ChatInputSendButton.vue';
import FilePreviewPanel from '../../components/chat/FilePreviewPanel.vue';
import ContextEventCard from '../../components/chat/ContextEventCard.vue';
import ScheduledTaskNoticeCard from '../../components/chat/ScheduledTaskNoticeCard.vue';
import ScheduledTasksModal from '../../components/chat/ScheduledTasksModal.vue';
import {useScheduledTaskNotifications} from '../../composables/useScheduledTaskNotifications';
import {useTokenUsageAlertToast} from '../../composables/useTokenUsageAlertToast';
import {useChatView} from './useChatView';
import {useExecutionElapsedTimer} from './executionElapsedTimer';
import type {DraftImageRef, SessionAttachmentRef} from '../../services/draft';
import {GitAPI, type GitWorktree} from '../../services/git';
import {ApiError} from '../../services/interceptor';
import {isOk} from '../../utils/api';
import {useInstructionPredict} from '../../composables/useInstructionPredict';
import {isCompletedTurnStatus} from '../../utils/turnStatus';
import {useUserConfigStore} from '../../stores/userConfigStore';
import Sidebar from '../../components/chat/Sidebar.vue';
import ChatTopBar from '../../components/chat/ChatTopBar.vue';
import type {SidebarTreeSlotProps} from '../../types/sidebarSlots';
import {SIDEBAR_SLOTS_KEY} from '../../types/sidebarSlots';
import SidebarWorkspaceTree from '../../components/chat/SidebarWorkspaceTree.vue';
import SidebarFooterBar from '../../components/chat/SidebarFooterBar.vue';
import WelcomeView from '../../components/chat/WelcomeView.vue';
import ChatMessageList from '../../components/chat/ChatMessageList.vue';
import ChatInputArea from '../../components/chat/ChatInputArea.vue';
import ProjectDropdown from '../../components/chat/ProjectDropdown.vue';
// 命令面契约：inputAreaRef 只按这 11 项命令使用，不再用 InstanceType 绑组件内部形状（B-5 阶段 1a）
import type {ChatInputCommands} from '../../types/chatInputCommands';
import type {ChatSession, MessageAttachment, PendingTaskEntry, WorkspaceBranchState, WorkspaceVO} from '../../types/chat';
import {sessionBelongsToWorkspace} from '../../composables/sidebar/useSessionGrouping';
import type {SplitDirection} from '../../types/splitView';
import {splitMessageAttachments, toSessionAttachmentRef} from '../../utils/messageAttachment';
import type {BackgroundTask} from '../../types/backgroundTask';
import {assertChatInputCommands} from '../../utils/assertChatInputCommands';
import TaskProgressDock from '../../components/chat/TaskProgressDock.vue';
import PendingChatQueuePanel from '../../components/chat/PendingChatQueuePanel.vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import PendingInteractionDock from '../../components/chat/PendingInteractionDock.vue';
import {collectDockedPendingInteractions} from '../../utils/promptCardGroups';
import ChatResendDialog from '../../components/chat/ChatResendDialog.vue';
import SettingsModal from '../settings/SettingsModal.vue';
import WorkspaceModal from '../../components/chat/WorkspaceModal.vue';
import TeamModal from '../../components/chat/TeamModal.vue';
import SubSessionDetailDrawer from '../../components/chat/SubSessionDetailDrawer.vue';
import SessionConnectionNotice from '../../components/chat/SessionConnectionNotice.vue';
import SubAgentSidePanel from '../../components/chat/SubAgentSidePanel.vue';
import SideChatPanel from '../../components/chat/SideChatPanel.vue';
import ChatSplitPane from '../../components/chat/ChatSplitPane.vue';
import TokenAuditPanel from '../../components/chat/TokenAuditPanel.vue';
import TurnFileChangePanel from '../../components/chat/TurnFileChangePanel.vue';
import LxInput from '../../components/common/LxInput.vue';
import LxMarqueeText from '../../components/common/LxMarqueeText.vue';

const inputAreaRef = ref<ChatInputCommands | null>(null);
/** 当前会话是否绑定了外部 ACP 智能体（由 ChatInputArea 解析后上抛）。 */
const isExternalAgent = ref(false);
/** 当前外部 ACP 智能体是否声明支持原生 session/fork（由 ChatInputArea 解析后上抛）。 */
const externalForkSupported = ref<boolean | null>(null);
/**
 * 会话级的执行绑定展示值与写入点均来自 {@code useChatView}：
 * 团队徽标与单 Agent 都由当前会话行派生，视图层不持可写副本。
 */

/**
 * 侧栏聊天的来源会话（null = 面板关闭）。
 *
 * <p>侧栏是独立根的旁路对话，面板自带一份事件流与输入区；这里只记「它是从哪个会话开的」，
 * 面板的建/查/切换全部由它自己的组合式完成（见 {@code useSideChat}）。</p>
 */
const sideChatSourceId = ref<string | null>(null);
/** 来源是否为子会话：只影响面板文案，不引入父子语义（侧栏 root_session_id 恒为 0）。 */
const sideChatSourceIsSubSession = ref(false);
/** 来源会话显示名：打开那一刻锁定，来源会话事后改名不该改这里的历史语义。 */
const sideChatSourceTitle = ref('');

const openSideChat = (sourceId: string | null | undefined, name: string, isSubSession: boolean): void => {
  if (sourceId == null || sourceId === '') return;
  // 同一个来源再点一次＝收起面板（入口是切换语义，不需要额外关按钮才能关）。
  if (sideChatSourceId.value === String(sourceId)) {
    sideChatSourceId.value = null;
    return;
  }
  sideChatSourceTitle.value = name;
  sideChatSourceIsSubSession.value = isSubSession;
  sideChatSourceId.value = String(sourceId);
};

/** 快捷指令 `/side-chat` 的入口：来源＝当前根会话（再触发一次即收起，panel 里也可自行关闭）。 */
const handleToggleSideChatFromInput = (): void => {
  const session = currentActiveSession.value;
  if (!session || session.id == null) return;
  openSideChat(String(session.id), session.title || '', false);
};

/** 子代理面板入口：来源＝正在查看的子会话（C1：子会话同样支持侧栏）。 */
const handleToggleSideChatFromSubSession = (): void => {
  const sub = activeViewingSubSessionVO.value;
  if (!sub || sub.id == null) return;
  openSideChat(String(sub.id), sub.name || sub.agentName || '', true);
};

/**
 * 会话页常驻右键菜单项：把「侧栏对话」登记进全站唯一的右键菜单（{@code common/ContextMenu.vue}）。
 *
 * <p>动作与输入栏 `/side-chat` 是同一个入口（{@link handleToggleSideChatFromInput}），再点一次即收起，
 * 不另开一条打开链路。合成口径由 {@code utils/contextMenu.ts} 的 {@code mergePageMenuItems} 定：
 * 空白处只出这一项，编辑区在可用的文本命令之后增量追加，图片与本地文件链接的菜单不动。
 * 没有当前会话时这一项干脆不出 —— 菜单里不留点了也没反应的灰项。</p>
 *
 * <p>登记随本页挂载生效、卸载撤销，其它页面（如 /models）的右键菜单完全不受影响。</p>
 *
 * <p>「问 AI」不在这里登记：它是选区命令，由探测层按「落点有没有选区」统一注入，
 * 本页只通过 {@link configureAskAiContext} 补会话标题 —— 探测层不知道路由，页内状态也不该穿过菜单。
 * 模型同样不在这里选：问 AI 走「其它模型配置」里的旁路模型，与聊天窗口当前模型无关。</p>
 */
const releaseAskAiContext = configureAskAiContext(() => ({
  sessionTitle: currentActiveSession.value?.title ?? '',
  sessionId: currentActiveSession.value?.id != null ? String(currentActiveSession.value.id) : null,
}));

/** 右键那一刻算页内命令：有当前会话时含侧栏对话，常驻重载页面与设置，菜单里不留灰项。 */
const pageMenuItems = (): readonly {command: PageMenuCommand}[] => {
  const items: {command: PageMenuCommand}[] = [];
  if (currentActiveSession.value?.id != null) {
    items.push({command: 'openSideChat'});
  }
  items.push({command: 'reloadPage'}, {command: 'openSettings'});
  return items;
};

const unregisterPageMenu = registerPageMenu({
  items: pageMenuItems,
  actions: {
    openSideChat: handleToggleSideChatFromInput,
    reloadPage: () => { void reloadPage(); },
    openSettings: () => handleOpenSettings(),
  },
});
onBeforeUnmount(() => {
  unregisterPageMenu();
  // 页面走了还留着会话名，会让别处的问 AI 顶着上一个会话的标题
  releaseAskAiContext();
});

/**
 * 「去聊天里说」能力注入：PlanCard 等深层卡片消费 CHAT_INPUT_FOCUS_KEY 取用本回调。
 *
 * <p>链路 ChatView → ChatMessageList → ChatMessageItem → PromptCard → PlanCard 是纯渲染祖先链，
 * 因此在此处 provide 即可被卡片 inject 到。反射取 `focusInput`（ChatInputArea 的 defineExpose），
 * 用可选链兜住「输入框尚未挂载 / 已卸载」的窗口期，避免点击时机竞态抛错。</p>
 */
provideChatInputFocus(() => inputAreaRef.value?.focusInput?.());

/**
 * dev 期命令面自检：确认 ChatInputArea 的 defineExpose 与 `ChatInputCommands` 契约一致。
 *
 * <p>为什么放在 `onMounted`：`inputAreaRef` 只有在子组件挂载后才有值，早于 `onMounted`
 * 永远是 null（会得到一条无意义的"目标为空"告警）。只在 DEV 执行，生产零开销。</p>
 */
const showWithAgentOpen = ref(false);
const showWithAgentPayload = ref<ShowWithAgentPayload | null>(null);

const handleShowWithAgentSend = async (data: ShowWithAgentSubmitData) => {
  showWithAgentOpen.value = false;
  const finalText = data.htmlDocument
    ? composeMessageWithDocuments(data.text, [data.htmlDocument])
    : data.text;
  const images: DraftImageRef[] = [];
  for (const file of data.files) {
    const ref = await uploadDraftImage(file);
    if (ref) images.push(ref);
  }
  void handleSendMessage(finalText, false, null, null, images);
};

const handleShowWithAgentInsert = (data: ShowWithAgentSubmitData) => {
  showWithAgentOpen.value = false;
  if (data.files.length > 0) {
    void inputAreaRef.value?.setAttachedImages(data.files);
  }
  if (data.htmlDocument) {
    inputAreaRef.value?.addPastedDocument(data.htmlDocument.content, { title: data.htmlDocument.title });
  }
  inputAreaRef.value?.setPageContext(data.pageContext);
  inputAreaRef.value?.setInputText(data.requirementText);
  inputAreaRef.value?.focusInput?.();
};

onMounted(() => {
  assertChatInputCommands(inputAreaRef.value, 'ChatView.onMounted');
  // 快捷键真源在后端个性化配置：先拉一次，读失败会回落默认值（任何功能都还能用）。
  void loadShortcutBindings();
  const offShowWithAgent = window.desktopAPI?.projectPage?.onShowWithAgent?.((payload: ShowWithAgentPayload) => {
    showWithAgentPayload.value = payload;
    showWithAgentOpen.value = true;
  });
  if (offShowWithAgent) {
    onBeforeUnmount(offShowWithAgent);
  }
});
const messagesContainerRef = ref<InstanceType<typeof ChatMessageList> | null>(null);
const { fileTabs, activeFileId, filePreviewOpen, openFilePreview, closeFileTab, refreshFile, runFileAction } = useFilePreview();

/**
 * 预览面板的内容模式 + 项目页面预览状态。
 *
 * <p>优先继承应用根组件 {@code App.vue} 注入的全局浏览器实例，使已打开的网页不随
 * 会话切换或路由切换销毁；仅在独立挂载 {@code ChatView} 的场景下回退创建本地实例。</p>
 */
const pagePreview = inject(PROJECT_PAGE_PREVIEW_KEY, null) ?? useProjectPagePreview();
provide(PROJECT_PAGE_PREVIEW_KEY, pagePreview);

const {
  previewPanelOpen,
  panelMounted,
  unifiedTabs,
  activeTabKey,
  planTabs,
  taskTabs,
  openTaskPreview,
  togglePreviewPanel,
  closePreviewPanel,
  createNewTab,
  activateTab,
  closeUnifiedTab,
  openFilePreviewInPanel,
  openPlanPreview,
  handleNewTabAction,
  fileTreeOpen,
  toggleFileTree,
} = useUnifiedPreviewTabs({
  fileTabs,
  activeFileId,
  filePreviewOpen,
  openFilePreview,
  closeFileTab,
  pagePreview,
  sessions: () => localSessions.value,
  t,
});

const previewPanelVisible = computed<boolean>(() => previewPanelOpen.value);
/** 侧栏宽度过渡信号：Sidebar 的 slideChange 上报，供右侧面板的原生网页视图停更。 */
const sidebarSliding = ref(false);
/** 主分屏画布：预览面板最大化期间要锁的是「它的」宽度，不是整列（列里可能还并排着分屏）。 */
const mainPaneRef = ref<HTMLElement | null>(null);
/**
 * 预览面板最大化遮盖（含进出过渡）期间锁定的对话画布宽度（px，0 表示随列自适应）。
 * 仅由 FilePreviewPanel 的 coverChange 单点置位与清除，面板卸载时也会补发 false。
 */
const lockedChatWidth = ref(0);
const handlePreviewCoverChange = (covering: boolean): void => {
  if (!covering) {
    lockedChatWidth.value = 0;
    return;
  }
  if (lockedChatWidth.value > 0) return;
  const width = Math.round(mainPaneRef.value?.getBoundingClientRect().width ?? 0);
  if (width > 0) lockedChatWidth.value = width;
};

/** 一条分屏：渲染哪条会话。 */
interface SplitPaneState {
  id: number;
  sessionId: string;
}

/** 一行分屏：行内多个分屏并排；行有稳定 id，删行不会让其它行换父节点。 */
interface SplitRowState {
  id: number;
  panes: SplitPaneState[];
}

/**
 * 会话拆分分屏的状态（纯视图态，不落库、不跨重启）。
 *
 * <p>不设数量上限：拥挤与否由用户自己判断，不在这里加隐式契约。
 * 结构是**二维**的：首行（主分屏那一行）右侧的追加位 {@code mainRowPanes}，
 * 加上下方逐行的 {@code splitRows}。「向右」并进当前最后一行，「向下」另起一行。</p>
 *
 * <p><b>为何不把方向当字段、每次现算行</b>：那样关掉一行里最后一个分屏，它后面那些「向右」的分屏
 * 会被重算进首行 —— 跨了 v-for 列表， Vue 会把它们卸载重建，事件流断开重连、输入与滚动全丢。</p>
 */
const mainRowPanes = ref<SplitPaneState[]>([]);
const splitRows = ref<SplitRowState[]>([]);
let splitSeq = 0;

/** 当前已拆出的会话 id（侧栏菜单据此把已经在分屏中的会话置灰）。 */
const splitPaneSessionIds = computed<string[]>(() => [
  ...mainRowPanes.value.map(pane => pane.sessionId),
  ...splitRows.value.flatMap(row => row.panes.map(pane => pane.sessionId)),
]);

/** 会话行菜单的「拆分 → 向右 / 向下」：把被点击的那条会话放进一条新分屏。 */
const handleSplitSession = (sessionId: string, direction: SplitDirection): void => {
  // 一条会话只在一个面板里：菜单已经把这两类置灰，这里守住单点入口，
  // 不让任何其它调用路径（快捷键、未改的菜单）造出第二条同会话面板。
  if (String(localActiveId.value ?? '') === sessionId || splitPaneSessionIds.value.includes(sessionId)) return;
  const pane: SplitPaneState = {id: ++splitSeq, sessionId};
  if (direction === 'down') {
    splitRows.value.push({id: ++splitSeq, panes: [pane]});
    return;
  }
  const lastRow = splitRows.value[splitRows.value.length - 1];
  (lastRow ? lastRow.panes : mainRowPanes.value).push(pane);
};

/** 关掉一条分屏：它所在的行空了就连行一起收。 */
const closeSplitPane = (paneId: number): void => {
  if (mainRowPanes.value.some(pane => pane.id === paneId)) {
    mainRowPanes.value = mainRowPanes.value.filter(pane => pane.id !== paneId);
    return;
  }
  if (!splitRows.value.some(row => row.panes.some(pane => pane.id === paneId))) return;
  splitRows.value = splitRows.value
    .map(row => ({...row, panes: row.panes.filter(pane => pane.id !== paneId)}))
    .filter(row => row.panes.length > 0);
};

/** 宿主会话列表里的标题：分屏自己那份实体只在打开时拉一次，改名靠这里跟上。 */
const sessionTitleOf = (sessionId: string): string =>
  localSessions.value.find(session => String(session.id) === sessionId)?.title?.trim() ?? '';

/** 工作区的展示项目名（优先自定义名，回落目录末段）：主视图与分屏共用同一口径。 */
const resolveWorkspaceDisplayName = (workspace?: {name?: string | null; hostDir?: string | null; workDir?: string | null} | null): string => {
  const name = workspace?.name?.trim();
  if (name) return name;
  const rawDir = (workspace?.hostDir || workspace?.workDir || '').trim().replace(/[\\/]+$/, '');
  if (!rawDir) return '';
  const sepIdx = Math.max(rawDir.lastIndexOf('/'), rawDir.lastIndexOf('\\'));
  return sepIdx >= 0 ? rawDir.slice(sepIdx + 1) : rawDir;
};

/** 解析会话所属工作区：与侧栏分组共用同一归属谓词（workspaceId 优先，回落唯一 workDir）。 */
const workspaceOfSession = (session: ChatSession | null | undefined): WorkspaceVO | null => {
  if (!session) return null;
  const list = localWorkspaces.value;
  return list.find(ws => sessionBelongsToWorkspace(session, ws, list)) ?? null;
};

/** 某条会话所属工作区的项目名（供分屏头按「项目名 / 会话名」与主视图对齐）。 */
const projectNameOfSession = (sessionId: string): string => {
  const session = localSessions.value.find(item => String(item.id) === sessionId) ?? null;
  return resolveWorkspaceDisplayName(workspaceOfSession(session));
};

/**
 * 分屏里的「分叉会话」：新会话归主视图（侧栏与主视图会话列表都在那里）。
 *
 * <p>分叉是后端建实体，成功后主视图会直接切到新会话，分屏本身不变。</p>
 */
const handleSplitPaneBranch = async (sessionId: string, turnId: string): Promise<void> => {
  await handleBranchSession(turnId, sessionId);
};

/**
 * 分屏面板的一整套绑定：两条渲染路径（首行 / 下方行）共用一份，避免两处各写一遍绑定。
 *
 * <p>弹窗类入口（设置 / 模型编辑 / 定时任务）是整页的，直接转给宿主；侧栏对话以本分屏的会话为来源。</p>
 */
const splitPaneBindings = (pane: SplitPaneState) => ({
  sessionId: pane.sessionId,
  sessionTitle: sessionTitleOf(pane.sessionId),
  projectName: projectNameOfSession(pane.sessionId),
  isDark: displayIsDark.value,
  models: localModels.value,
  onClose: () => closeSplitPane(pane.id),
  onBranch: (turnId: string) => { void handleSplitPaneBranch(pane.sessionId, turnId); },
  onOpenSettings: handleOpenSettings,
  onOpenSettingsTab: handleOpenSettingsTab,
  onOpenModelEditor: handleOpenModelEditor,
  onOpenScheduledTasks: () => { isScheduledTasksModalOpen.value = true; },
  onOpenSideChat: () => { openSideChat(pane.sessionId, sessionTitleOf(pane.sessionId), false); },
});

/** 快捷键绑定的只读视图：设置页保存后即时生效，标题提示跟着一起变。 */
const shortcuts = useShortcuts();
const togglePreviewPanelTitle = computed<string>(() => {
  const shortcut = shortcuts.label('togglePreview', window.desktopAPI?.platform);
  return `${t('filePreview.togglePanel')} (${shortcut})`;
});
/** 顶部横条左侧展示的会话名：空态（未建会话 / 待首次发送）给占位文案，不留一段空白。 */
const headerSessionName = computed<string>(() => currentActiveSession.value?.title?.trim() || t('chat.sidebar.newSession'));

/**
 * 当前会话关联的工作区。
 *
 * <p>有当前会话时严格按该会话自身的归属（{@link workspaceOfSession}）解析，不再因会话缺
 * {@code workspaceId} 而回落 {@code localActiveWorkspaceId}（那会把上一个工作区名串到当前会话头上）；
 * 仅在尚无当前会话时回落当前选中的工作区。</p>
 */
const activeWorkspace = computed(() => {
  if (currentActiveSession.value) {
    return workspaceOfSession(currentActiveSession.value);
  }
  const targetId = localActiveWorkspaceId.value;
  if (targetId == null || String(targetId) === '') return null;
  return localWorkspaces.value.find(item => String(item.id) === String(targetId)) ?? null;
});

/** 顶部横条左侧展示的项目名：按「项目名 / 会话名」前置；未绑定工作区时为空，不渲染多余斜杠。 */
const headerProjectName = computed<string>(() => resolveWorkspaceDisplayName(activeWorkspace.value));

/** 当前激活工作区的本机目录（供终端等常驻插件定位默认 cwd）。 */
const activeWorkspaceDir = computed<string | null>(() => {
  const dir = (activeWorkspace.value?.hostDir || activeWorkspace.value?.workDir || '').trim();
  return dir || null;
});

const handleLineReviewAccepted = (sessionId: string | number): void => {
  handleExternalAcceptance(sessionId);
};

provide(FILE_PREVIEW_KEY, openFilePreviewInPanel);
provide(PLAN_PREVIEW_KEY, openPlanPreview);

/** 关掉一张提示卡：只影响这一张，别的事实不受牵连。 */
const handleDismissContextFact = (id: string): void => {
  contextFacts.dismiss(id);
};

const isScheduledTasksModalOpen = ref(false);

const scheduledNotifications = useScheduledTaskNotifications();
useTokenUsageAlertToast();
const handleOpenScheduledSession = (sessionId: string): void => {
  void handleSelectSidebarSession(sessionId);
};

/**
 * 打开一条后台任务的输出：落在右侧预览面板，而不是窄条列表下面。
 *
 * <p>标签标题取任务用途，缺省回落到命令本身；同一任务只有一张标签，重复点击只是激活它。</p>
 */
const handleOpenTaskPreview = (task: BackgroundTask): void => {
  openTaskPreview({ id: task.id, title: task.intention?.trim() || task.command });
};

/** 从底部团队协作胶囊切到右侧子代理轨迹面板时，先收起会遮挡它的文件预览面板。 */const handleSelectSubSessionFromDock = (id: string | number): void => {
  closePreviewPanel();
  void handleSelectSubSessionOption(id);
};

/** 处理预览面板与实现计划向对话发起的协同请求：autoSend 时直接发送给 AI，否则回填输入框。 */
const handlePreviewSendToChat = async (payload: { prompt: string; files?: File[]; autoSend?: boolean }): Promise<void> => {
  const prompt = payload.prompt?.trim();
  if (!prompt) return;
  const files = payload.files && payload.files.length > 0 ? payload.files : [];
  if (payload.autoSend) {
    const images: DraftImageRef[] = [];
    for (const file of files) {
      const ref = await uploadDraftImage(file);
      if (ref) images.push(ref);
    }
    void handleSendMessage(prompt, false, null, null, images);
    return;
  }
  if (files.length > 0) {
    void inputAreaRef.value?.setAttachedImages(files);
  }
  inputAreaRef.value?.setInputText(payload.prompt);
  inputAreaRef.value?.focusInput?.();
};

/**
 * 撤销待发送消息：仅在后端成功移除后回写输入框并聚焦，避免原文被自动发出。
 *
 * <p>附件必须先取字节再撤销 —— 撤销会把磁盘上的附件一起删掉，顺序反了就只能回填出文字。</p>
 *
 * <p>「编辑」不走这里：编辑是原位更新（`PUT`），撤销才是「把这条拿回来当新消息」。</p>
 */
const handlePendingRestore = async (entry: PendingTaskEntry): Promise<void> => {
  const restored = await pendingQueue.attachmentFiles(entry);
  const restoredFiles = splitMessageAttachments(entry.attachments).files;
  const cancelled = await pendingQueue.cancel(entry.id);
  if (!cancelled) return;
  editingPending.value = null;
  inputAreaRef.value?.setInputText(entry.input);
  if (restored.length) void inputAreaRef.value?.setAttachedImages(restored.map(item => item.file));
  if (restoredFiles.length) {
    inputAreaRef.value?.restoreDocumentAttachments(restoredFiles.map(toSessionAttachmentRef));
  }
  inputAreaRef.value?.focusInput?.();
};

/**
 * 正在原地编辑的那条待发送消息。
 *
 * <p>`pairs` 是「队列附件 id ↔ 上传后得到的草稿图片 id」的对应表：提交时看这个草稿图片 id
 * 还在不在输入区列表里，就知道用户保留了哪几张队列附件（按 id 比，同名图不会串）。
 * `docs` 记录原条目的文件附件元信息，用户可在横幅上点击移除。</p>
 */
const editingPending = ref<{id: string; pairs: Array<{queueId: string; draftId: string}>; docs: MessageAttachment[]} | null>(null);

const removeEditingPendingDoc = (docId: string): void => {
  if (!editingPending.value) return;
  editingPending.value.docs = editingPending.value.docs.filter(doc => doc.id !== docId);
};

/**
 * 编辑：把这条的文本与图片回填到输入区，**不撤销**。
 *
 * <p>不撤销是这次改动的重点 —— 撤销会删掉磁盘附件，用户只要点发送就得把图重新传一遍；
 * 原位更新则是「同一行、同一批文件」。</p>
 */
const handlePendingEdit = async (entry: PendingTaskEntry): Promise<void> => {
  const restored = await pendingQueue.attachmentFiles(entry);
  const refs = await inputAreaRef.value?.setAttachedImages(restored.map(item => item.file)) ?? [];
  const pairs: Array<{queueId: string; draftId: string}> = [];
  restored.forEach((item, index) => {
    const ref = refs[index];
    if (ref) pairs.push({queueId: item.id, draftId: ref.id});
  });
  editingPending.value = {id: entry.id, pairs, docs: [...splitMessageAttachments(entry.attachments).files]};
  inputAreaRef.value?.setInputText(entry.input);
  inputAreaRef.value?.focusInput?.();
};

/** 放弃编辑：队列里那条**原样留着**（没撤销过），输入区清空即可。 */
const cancelQueuedEdit = (): void => {
  editingPending.value = null;
  inputAreaRef.value?.setInputText('');
  inputAreaRef.value?.setAttachedImage(null);
};

/**
 * 编辑态提交：只改正文、被保留的图片与文件附件、新增图片与新 @ 的会话附件，外加执行体与 `plan` 单轮标记。
 *
 * <p>保留判定用**草稿图片 id**（`pairs` 里记下的那个）：回填进输入区的图一上传就换成了新的
 * 草稿 id，但对应表把「队列附件 id」和它绑在一起，用户删掉的那张就不在列表里。</p>
 *
 * <p>被保留的图片与文件统一合并为 {@code keptAttachmentIds} 提交；新 @ 的会话附件通过
 * {@code attachments} 传入。</p>
 */
const handleUpdateQueuedMessage = async (text: string, plan: boolean,
                                          _agentId: string | number | null | undefined,
                                          images: DraftImageRef[],
                                          attachments: SessionAttachmentRef[]): Promise<boolean> => {
  const editing = editingPending.value;
  if (!editing) return false;
  const keptImageIds = editing.pairs
    .filter(pair => images.some(image => image.id === pair.draftId))
    .map(pair => pair.queueId);
  const keptAttachmentIds = [...keptImageIds, ...editing.docs.map(doc => doc.id)];
  const known = new Set(editing.pairs.map(pair => pair.draftId));
  const added = images.filter(image => !known.has(image.id));
  const updated = await submitPendingEdit(editing.id, text, plan, keptAttachmentIds, added,
    attachments.map(item => item.id));
  if (updated) editingPending.value = null;
  return updated;
};

const {
  isSidebarCollapsed,
  toggleSidebar,
  isSettingsOpen,
  settingsInitialTab,
  isSending,
  canQueueMessage,
  pendingQueue,
  handleQueueMessage,
  submitPendingEdit,
  selectedTeamId,
  isWorkspaceModalOpen,
  isTeamModalOpen,
  selectedSubSessionForDetail,
  activeViewingSubSessionId,
  isSubPanelOpen,
  isSubSessionDetailOpen,
  availableSubSessionItems,
  isLoadingSubMessages,
  subMessagesError,
  localSessions,
  localActiveId,
  localModels,
  localWorkspaces,
  localActiveWorkspaceId,
  initialListsSettled,
  selectedModelId,
  accessMode,
  envType,
  selectedAgentId,
  handleResendUnsent,
  handleBranchSession,
  executionControls,
  pausedActions,
  pauseControl,
  backgroundTasks,
  checklist,
  subTaskProgress,
  contextFacts,
  reasoningEffort,
  reasoningEffortPending,
  contextWindow,
  contextWindowPending,
  displayIsDark,
  currentActiveSession,
  displayedMessages,
  contextUsageIndicator,
  hasMessages,
  streamHealthState,
  handleReconnectStream,
  lastAssistantIndex,
  shouldAutoScroll,
  isNearBottom,
  isLoadingMoreHistory,
  historyLoadError,
  isLoadingCurrentSession,
  sessionLoadError,
  initLoadError,
  messageTurnMap,
  activeSubSessionTurnMap,
  activeSubSessionMessages,
  activeViewingSubSessionVO,
  hasMoreSubMessages,
  isLoadingMoreSubMessages,
  handleLoadMoreSubSessionHistory,
  canChangeWorkspace,
  ensurePreviewSession,
  uploadDraftImage,
  deleteDraftImage,
  uploadDraftAttachment,
  saveDraftNow,
  handleSelectSidebarSession,
  handleNewSession,
  handleDeleteSession,
  handleDeleteSessions,
  handleSessionsRemoved,
  handleRenameSession,
  handleTogglePin,
  handleExportSession,
  handleClearCurrentSession,
  handleClearSessions,
  handleSelectWorkspace,
  handleOpenNewWorkspace,
  handleSaveWorkspace,
  handleDeleteWorkspace,
  handleOpenTeamModal,
  handleTeamCreated,
  handleUpdateTeam,
  bindingLocked,
  handleOpenModels,
  handleOpenModelEditor,
  handleUpdateModel,
  handleUpdateAgent,
  handleUpdateReasoningEffort,
  handleUpdateContextWindow,
  handleUpdateAccessMode,
  handleOpenSettings,
  handleOpenSettingsTab,
  handleCloseSettings,
  handleModelUpdated,
  handleToggleTheme,
  handleSendMessage,
  handleExternalAcceptance,
  handleCompactContext,
  activeGoal,
  handleSetGoal,
  handleClearGoal,
  isCompacting,
  handleStopGeneration,
  browserHudActive,
  decideToolCall,
  answerChoices,
  handleSelectPrompt,
  handleLoadMoreHistory,
  handleRetryLoadMoreHistory,
  handleRetrySessionLoad,
  handleRetrySubSessionMessages,
  handleSelectSubSessionOption,
  handleScrollToBottomClick,
  handleMessagesScroll,
  handleMessagesWheel,
  handleTouchStart,
  handleTouchMove,
  searchNav,
  highlightedMessageId,
  userMessageRevision,
  handleJumpToUserMessage,
  handleClearOutlineHighlight,
  handleSelectSearchResult,
  handleClearSearchMatch,
  handleSearchNavPrev,
  handleSearchNavNext,
} = useChatView({ inputAreaRef, messagesContainerRef, isExternalAgent, subSessionPanelVisible: computed(() => !previewPanelVisible.value), pagePreview });

/** 对外将团队委派子代理交给消息列表与概览抽屉。 */
const teamSubSessions = computed(() => currentActiveSession.value?.subSessions ?? []);

/** 被编辑的那条从队列消失（被派发 / 被别处撤销）时退出编辑态，别让输入框悬在一个不存在的目标上。 */
watch(() => pendingQueue.snapshot.value, snapshot => {
  const editing = editingPending.value;
  if (!editing || !snapshot) return;
  if (!snapshot.entries.some(entry => entry.id === editing.id)) editingPending.value = null;
});

/**
 * 窄窗三栏互斥守卫：左侧栏（256）+ 对话列下限（400）+ 右侧面板下限（320）= 976px。
 * 视口低于该值时，左右两侧不同时展开，保证对话列始终不低于可用宽度。
 */
const THREE_COLUMN_MIN_WIDTH = 976;
const isThreeColumnCramped = (): boolean =>
  typeof window !== 'undefined' && window.innerWidth < THREE_COLUMN_MIN_WIDTH;
const hasOpenRightPanel = computed(() =>
  previewPanelVisible.value
  || Boolean(sideChatSourceId.value)
  || (isSubPanelOpen.value && availableSubSessionItems.value.length > 0)
);

watch(isSidebarCollapsed, (collapsed) => {
  if (collapsed || !hasOpenRightPanel.value || !isThreeColumnCramped()) return;
  if (previewPanelVisible.value) closePreviewPanel();
  if (sideChatSourceId.value) sideChatSourceId.value = null;
  if (isSubPanelOpen.value) isSubPanelOpen.value = false;
});

watch(hasOpenRightPanel, (open) => {
  if (!open || isSidebarCollapsed.value || !isThreeColumnCramped()) return;
  isSidebarCollapsed.value = true;
});

/**
 * 窗口级快捷键分发：只把已有入口再调一次，不新增任何业务分支。
 *
 * <p>目标态全部读当前 ref，所以「设置页改完立即生效」不需要重新挂监听 —— 监听只挂一次，
 * 绑定表由 {@link useShortcuts} 的模块级真源提供。</p>
 */
useGlobalShortcuts(() => ({
  toggleSidebar,
  togglePreview: togglePreviewPanel,
  // 设置页是「开关」语义：已经打开时按下应关闭，否则这个键永远只能开不能关。
  toggleSettings: () => { if (isSettingsOpen.value) handleCloseSettings(); else handleOpenSettings(); },
  newSession: () => { startNewSession(); },
}));

watch(isSending, (next, prev) => {
  if (prev && !next) {
    runTurnFinishedHooks({ sessionId: localActiveId.value });
  }
});

watch(localActiveId, (next, prev) => {
  if (next !== prev) {
    runSessionChangeHooks({ sessionId: next, previousSessionId: prev });
  }
});

/**
 * 会话被删掉（单删 / 批量删 / 清空）后，对应分屏跟着收掉。
 *
 * <p>判据就是「宿主会话列表里还有没有这条会话」：删除成功与否由列表说话——被后端拒绝时
 * （会话在执行中）列表不变，分屏也就不会莫名其妙消失；否则分屏会挂在一个已不存在的会话上
 * 继续报错重连，卸载时还要向它写草稿。</p>
 */
watch(localSessions, (sessions) => {
  if (!initialListsSettled.value) return;
  const alive = new Set(sessions.map(session => String(session.id)));
  const keep = (pane: SplitPaneState): boolean => alive.has(pane.sessionId);
  if (mainRowPanes.value.some(pane => !keep(pane))) {
    mainRowPanes.value = mainRowPanes.value.filter(keep);
  }
  if (splitRows.value.some(row => row.panes.some(pane => !keep(pane)))) {
    splitRows.value = splitRows.value
      .map(row => ({...row, panes: row.panes.filter(keep)}))
      .filter(row => row.panes.length > 0);
  }
});

/**
 * 主视图切到已在分屏里的会话：对应分屏收掉。
 *
 * <p>同一条会话同时出现在两个面板会各持一份草稿与一条事件流：失焦/卸载时两边互相覆写草稿。
 * 因此坚持「一条会话只在一个面板里」；内容已经进了主视图，收起分屏不会丢东西，给一句提示免得像凭空消失。</p>
 */
watch(localActiveId, (next) => {
  if (next == null) return;
  const target = String(next);
  const owner = [...mainRowPanes.value, ...splitRows.value.flatMap(row => row.panes)]
    .find(pane => pane.sessionId === target);
  if (!owner) return;
  closeSplitPane(owner.id);
  toast(t('chat.splitPane.autoClosed'));
});

// 必须在 useChatView 初始化 currentActiveSession 之后再 immediate watch，否则会触发 TDZ 白屏。
watch(headerSessionName, (sessionName) => {
  if (typeof document !== 'undefined') {
    document.title = resolveWindowTitle(sessionName);
  }
}, { immediate: true });

/**
 * 当前激活工作区的本地 Git 分支与工作树状态。
 *
 * <p>仅在绑定工作区且后端确认目录位于 Git 仓库内时展示输入区分支控件；切换工作区时重置状态并用
 * 递增序号丢弃过期响应，避免上一个项目的分支串到新项目。</p>
 *
 * <p>同样必须放在 useChatView 初始化 currentActiveSession 之后：watch 创建时会立即求值一次
 * getter 取旧值，经 activeWorkspace 读到尚未初始化的 currentActiveSession 会触发 TDZ。</p>
 */
const workspaceIsGitRepo = ref(false);
const localWorkspaceBranches = ref<string[]>([]);
const selectedWorkspaceBranch = ref<string | null>(null);
const useWorkspaceWorktree = ref(false);
const checkedOutBranches = ref<Record<string, string>>({});
const workspaceBranchesLoading = ref(false);
let branchLoadSeq = 0;

/**
 * 已被检出分支的归属表：分支 → 检出它的工作树目录。
 *
 * <p>当前分支（本工作区自己的检出）不进表：同一分支不会被两个工作树同时检出，
 * 它在菜单里以当前分支的勾选态表达；表里的分支在菜单里置灰不可切换。</p>
 */
const collectCheckedOutBranches = (
  worktrees: readonly GitWorktree[],
  currentBranch: string | null,
): Record<string, string> => {
  const map: Record<string, string> = {};
  for (const worktree of worktrees) {
    if (!worktree.branch || worktree.branch === currentBranch) continue;
    map[worktree.branch] = worktree.path;
  }
  return map;
};

const extractGitError = (err: unknown, fallback: string): string => {
  if (err instanceof ApiError) {
    return err.rawMessage || err.message || fallback;
  }
  if (err instanceof Error && err.message) {
    return err.message;
  }
  return fallback;
};

const loadWorkspaceBranches = async (cwd: string, options?: { silent?: boolean }): Promise<void> => {
  const seq = ++branchLoadSeq;
  workspaceBranchesLoading.value = true;
  try {
    const statusRes = await GitAPI.status(cwd);
    if (seq !== branchLoadSeq) return;
    if (!isOk(statusRes.code) || !statusRes.data?.isRepo) {
      workspaceIsGitRepo.value = false;
      localWorkspaceBranches.value = [];
      selectedWorkspaceBranch.value = null;
      useWorkspaceWorktree.value = false;
      checkedOutBranches.value = {};
      if (!isOk(statusRes.code) && !options?.silent) {
        toast(statusRes.errMsg || '读取仓库状态失败', 'danger');
      }
      return;
    }

    workspaceIsGitRepo.value = true;
    selectedWorkspaceBranch.value = statusRes.data.branch ?? null;

    const branchRes = await GitAPI.listBranches(cwd, false);
    if (seq !== branchLoadSeq) return;
    if (isOk(branchRes.code) && branchRes.data) {
      localWorkspaceBranches.value = branchRes.data.items
        .filter(item => !item.remote)
        .map(item => item.name);
      selectedWorkspaceBranch.value = branchRes.data.current ?? selectedWorkspaceBranch.value;
    } else if (!options?.silent) {
      toast(branchRes.errMsg || '读取本地分支失败', 'danger');
    }

    // 工作树列表决定哪些分支已在别处检出：这些分支在主检出上切不过去，菜单置灰说明。
    const worktreeRes = await GitAPI.listWorktrees(cwd);
    if (seq !== branchLoadSeq) return;
    if (isOk(worktreeRes.code) && worktreeRes.data) {
      checkedOutBranches.value = collectCheckedOutBranches(worktreeRes.data.items, selectedWorkspaceBranch.value);
    } else {
      checkedOutBranches.value = {};
      if (!options?.silent) {
        toast(worktreeRes.errMsg || '读取工作树失败', 'danger');
      }
    }
  } catch (err: unknown) {
    if (seq === branchLoadSeq && !options?.silent) {
      toast(extractGitError(err, '读取本地分支失败'), 'danger');
    }
  } finally {
    if (seq === branchLoadSeq) {
      workspaceBranchesLoading.value = false;
    }
  }
};

watch(activeWorkspaceDir, (cwd) => {
  branchLoadSeq += 1;
  workspaceIsGitRepo.value = false;
  localWorkspaceBranches.value = [];
  selectedWorkspaceBranch.value = null;
  useWorkspaceWorktree.value = false;
  checkedOutBranches.value = {};
  workspaceBranchesLoading.value = false;
  if (cwd) {
    void loadWorkspaceBranches(cwd, { silent: true });
  }
}, { immediate: true });

const activeWorkspaceBranchState = computed<WorkspaceBranchState | null>(() => {
  if (!activeWorkspace.value || !workspaceIsGitRepo.value) return null;
  return {
    projectName: headerProjectName.value,
    currentBranch: selectedWorkspaceBranch.value,
    branches: localWorkspaceBranches.value,
    checkedOutBranches: checkedOutBranches.value,
    useWorktree: useWorkspaceWorktree.value,
    loading: workspaceBranchesLoading.value,
  };
});

const handleOpenBranchMenu = (): void => {
  const cwd = activeWorkspaceDir.value;
  if (!cwd) return;
  void loadWorkspaceBranches(cwd);
};

const handleSelectBranch = async (branch: string): Promise<void> => {
  const cwd = activeWorkspaceDir.value;
  if (!cwd) return;
  if (branch === selectedWorkspaceBranch.value && !useWorkspaceWorktree.value) return;
  try {
    const res = await GitAPI.switchBranch({ cwd, name: branch, create: false, startPoint: null });
    if (isOk(res.code) && res.data) {
      selectedWorkspaceBranch.value = res.data.branch ?? branch;
      useWorkspaceWorktree.value = false;
    } else {
      toast(res.errMsg || '切换分支失败', 'danger');
    }
  } catch (err: unknown) {
    toast(extractGitError(err, '切换分支失败'), 'danger');
  }
};

const handleToggleWorktree = (enabled: boolean): void => {
  useWorkspaceWorktree.value = enabled;
};

/** 新建分支：以当前 HEAD 为起点创建并检出，随后刷分支列表与检出归属。 */
const handleCreateBranch = async (name: string): Promise<void> => {
  const cwd = activeWorkspaceDir.value;
  if (!cwd) return;
  try {
    const res = await GitAPI.switchBranch({ cwd, name, create: true, startPoint: null });
    if (isOk(res.code) && res.data) {
      selectedWorkspaceBranch.value = res.data.branch ?? name;
      useWorkspaceWorktree.value = false;
      await loadWorkspaceBranches(cwd, { silent: true });
    } else {
      toast(res.errMsg || '新建分支失败', 'danger');
    }
  } catch (err: unknown) {
    toast(extractGitError(err, '新建分支失败'), 'danger');
  }
};

/** 删除分支：分支列表以删除后的服务端回执为准，不在本地推算。 */
const handleDeleteBranch = async (branch: string): Promise<void> => {
  const cwd = activeWorkspaceDir.value;
  if (!cwd) return;
  try {
    const res = await GitAPI.deleteBranch({ cwd, name: branch });
    if (isOk(res.code) && res.data) {
      localWorkspaceBranches.value = res.data.items
        .filter(item => !item.remote)
        .map(item => item.name);
    } else {
      toast(res.errMsg || '删除分支失败', 'danger');
    }
  } catch (err: unknown) {
    toast(extractGitError(err, '删除分支失败'), 'danger');
  }
};

onBeforeUnmount(() => {
  if (typeof document !== 'undefined') {
    document.title = DEFAULT_WINDOW_TITLE;
  }
});

/** 有会话就能就地改名：会话 id 一律是后端权威 id，没有「临时会话」这个例外了。 */
const canRenameHeaderTitle = computed<boolean>(() => currentActiveSession.value?.id != null);

/** 标题悬停提示：可改名时补一句双击提示；不可改名时只显示全名（截断后仍能看全）。 */
const headerTitleTooltip = computed<string>(() =>
  canRenameHeaderTitle.value
    ? `${headerSessionName.value}\n${t('chat.view.renameHint')}`
    : headerSessionName.value
);

/** 标题输入框元素：模板用字符串 ref 绑定，交给 useInlineRename 聚焦并全选。 */
const headerTitleInputRef = ref<TextEditable | null>(null);

/**
 * 顶部横条标题的就地重命名。
 *
 * <p>写入仍走 {@link handleRenameSession}（会话改名的唯一入口，改完即写回本地列表）；
 * 这里只持有编辑态。目标会话 id 在进入编辑那一刻锁定，编辑途中切会话不会把名字写到别人头上。</p>
 */
const {
  editing: isHeaderTitleEditing,
  draft: headerTitleDraft,
  start: startHeaderTitleRename,
  commitEdit: commitHeaderTitleRename,
  handleKeydown: handleHeaderTitleKeydown,
} = useInlineRename<string>({
  inputRef: headerTitleInputRef,
  canEdit: () => canRenameHeaderTitle.value,
  readValue: () => currentActiveSession.value?.title ?? '',
  readTarget: () => {
    const id = currentActiveSession.value?.id;
    return id == null ? null : String(id);
  },
  commit: (name: string, sessionId: string): void => {
    void handleRenameSession(sessionId, name);
  },
});

/** 配置真源（与 useChatView 同一个 store 实例）：这里只读指令预测模型是否配置。 */
const userConfig = useUserConfigStore();

/**
 * 指令预测：最后一轮的完成状态与轮次 id 全部取自后端下发的事实。
 *
 * <p>末轮 id 取「最后一条带 turnId 的消息」；是否生成由该轮 {@code turns[turnId].status}
 * 决定 —— 只有 COMPLETED 才算「正常完成」，失败/取消即便有终态正文也不预测。</p>
 */
const lastTurnId = computed<string | null>(() => {
  const messages = displayedMessages.value;
  for (let index = messages.length - 1; index >= 0; index--) {
    const turnId = messages[index]?.turnId;
    if (turnId) return String(turnId);
  }
  return null;
});

const lastTurnCompleted = computed<boolean>(() => {
  const turnId = lastTurnId.value;
  if (!turnId) return false;
  const turn = currentActiveSession.value?.turns?.[turnId];
  return turn != null && isCompletedTurnStatus(String(turn.status));
});

/**
 * 末轮已落盘的文件编辑次数（带记录标识的工具行个数）。
 *
 * <p>改动清单面板把它当回查信号：执行中每完成一次文件编辑，工具块就带着新的记录标识回来，
 * 计数一变面板就再查一次；流式正文帧不会改变它，因此面板不会变成请求放大器。</p>
 */
const lastTurnFileEditCount = computed<number>(() => {
  const turnId = lastTurnId.value;
  if (!turnId) return 0;
  const bubble = displayedMessages.value.find(message => message.role === 'assistant' && message.turnId === turnId);
  return (bubble?.toolCalls ?? []).filter(trace => !!trace.recordId).length;
});

const dockedPendingInteractions = computed(() => collectDockedPendingInteractions(displayedMessages.value));

const browserOverlayPayload = computed(() => {
  const tab = pagePreview.activeTab.value;
  const browserSessionActive = browserHudActive.value
    || Boolean(tab?.agentGlowActive || tab?.agentBusy || tab?.agentPaused || tab?.agentWaitingUser);
  return selectBrowserOverlayPayload({
    entries: dockedPendingInteractions.value.entries,
    sessionId: localActiveId.value ?? undefined,
    browserSessionActive,
  });
});

let lastBrowserOverlaySig = '';
let lastBrowserOverlayTabId = '';

watch(
  () => [
    browserOverlayPayload.value,
    pagePreview.open.value,
    pagePreview.activeTabId.value,
    displayIsDark.value,
  ] as const,
  ([overlay, isOpen, tabId, dark]) => {
    const updateAgentHud = window.desktopAPI?.projectPage?.updateAgentHud;
    if (!updateAgentHud) return;
    if (!isOpen || !tabId) {
      if (lastBrowserOverlaySig) {
        const prevTab = lastBrowserOverlayTabId;
        lastBrowserOverlaySig = '';
        lastBrowserOverlayTabId = '';
        void updateAgentHud({
          tabId: prevTab,
          overlay: null,
          active: false,
          phase: '',
          isDark: dark,
        }).catch(() => undefined);
      }
      return;
    }
    if (!overlay) {
      if (lastBrowserOverlaySig) {
        const prevTab = lastBrowserOverlayTabId || tabId;
        lastBrowserOverlaySig = '';
        lastBrowserOverlayTabId = '';
        const keepActive = browserHudActive.value && prevTab === tabId;
        void updateAgentHud({
          tabId: prevTab,
          overlay: null,
          active: keepActive,
          phase: keepActive ? 'thinking' : '',
          isDark: dark,
        }).catch(() => undefined);
      }
      return;
    }
    const sig = JSON.stringify([tabId, dark, overlay]);
    if (sig === lastBrowserOverlaySig) return;
    if (lastBrowserOverlayTabId && lastBrowserOverlayTabId !== tabId) {
      void updateAgentHud({
        tabId: lastBrowserOverlayTabId,
        overlay: null,
        active: false,
        phase: '',
        isDark: dark,
      }).catch(() => undefined);
    }
    lastBrowserOverlaySig = sig;
    lastBrowserOverlayTabId = tabId;
    void updateAgentHud({
      tabId,
      active: true,
      phase: 'waiting_user',
      overlay,
      isDark: dark,
    }).catch(() => undefined);
  },
  {immediate: true},
);

const unsubscribeBrowserHudAction = pagePreview.onHudAction?.((event) => {
  void dispatchBrowserHudAction(event.payload, {
    decideToolCall,
    answerChoices,
    getActiveTab: () =>
      pagePreview.tabs.value.find(tab => tab.id === event.tabId) ?? pagePreview.activeTab.value,
  }).catch((err: unknown) => {
    const message = err instanceof Error ? err.message : String(err || '');
    toast(message || t('chat.approval.submitFailed'), 'danger');
    const targetTab = event.tabId || lastBrowserOverlayTabId;
    if (targetTab) {
      void window.desktopAPI?.projectPage?.updateAgentHud?.({
        tabId: targetTab,
        resetSubmitting: true,
      }).catch(() => undefined);
    }
  });
});
onBeforeUnmount(() => {
  unsubscribeBrowserHudAction?.();
  if (lastBrowserOverlaySig && lastBrowserOverlayTabId) {
    const prevTab = lastBrowserOverlayTabId;
    lastBrowserOverlaySig = '';
    lastBrowserOverlayTabId = '';
    void window.desktopAPI?.projectPage?.updateAgentHud?.({
      tabId: prevTab,
      overlay: null,
      active: false,
      phase: '',
    }).catch(() => undefined);
  }
});

/** 输入框是否为空的镜像：预测闸门之一（有草稿就不该计时）。由 ChatInputArea 上抛。 */
const draftEmpty = ref(true);

const { suggestion: instructionPrediction, clear: clearInstructionPrediction } = useInstructionPredict({
  sessionId: computed(() => localActiveId.value),
  rootSessionId: computed(() => currentActiveSession.value?.rootSessionId ?? null),
  turnId: lastTurnId,
  turnCompleted: lastTurnCompleted,
  // 后端以「旁路模型 + 指令预测开关」共同表示功能开启：前端据此免发必然返回空的请求。
  enabled: computed(() => userConfig.bypassModelId != null && userConfig.bypassPrediction === true),
  inputEmpty: computed(() => draftEmpty.value),
});

/** 新建会话的准备入口。 */
const startNewSession = (workspaceId?: string | number | null): void => {
  void handleNewSession(workspaceId);
};

const handleSidebarSessionSelect = (id: string): void => {
  if (localSessions.value.some(session => session.subSessions?.some(sub => String(sub.id) === id))) closePreviewPanel();
  void handleSelectSidebarSession(id);
};

/**
 * 用量审计浮动面板的展开态。
 *
 * <p>放在页面级而不是面板内部：触发按钮在消息区右上角入口行里，面板本身是绝对定位抽屉，
 * 二者需要共享同一个开关。默认收起 —— 这是辅助诊断面板，不该默认占屏。</p>
 */
const isTokenAuditOpen = ref(false);

/**
 * 改动清单浮动面板的展开态。
 *
 * <p>与用量审计同一套浮层锚点（右上角抽屉），因此两个面板互斥：开一个就收另一个 ——
 * 两块浮层叠在同一坐标上，后开的会把先开的盖住却仍占着请求。默认收起。</p>
 */
const isChangeListOpen = ref(false);

/** 两个浮层入口互斥：打开其中一个时收起另一个。 */
const toggleTokenAudit = (): void => {
  isTokenAuditOpen.value = !isTokenAuditOpen.value;
  if (isTokenAuditOpen.value) isChangeListOpen.value = false;
};

const toggleChangeList = (): void => {
  isChangeListOpen.value = !isChangeListOpen.value;
  if (isChangeListOpen.value) isTokenAuditOpen.value = false;
};

const { elapsedText: executionElapsedText } = useExecutionElapsedTimer({
  isRunning: isSending,
  sessionId: computed(() => localActiveId.value),
  turns: computed(() => currentActiveSession.value?.turns),
});


// 卡片决策提交能力：注入给深层卡片组件（PlanCard / ApprovalCard / RequireChoiceCard）
provide(DECIDE_TOOL_CALL_KEY, decideToolCall);
provide(ANSWER_CHOICES_KEY, answerChoices);


// 默认实现与插件槽位合并：未覆盖字段自动回落内置默认组件。
const messageSlots = shallowReactive({
  body: pluginSlots.chatMessage.body ?? MessageBodyDefault,
  actions: pluginSlots.chatMessage.actions ?? MessageActionsBar,
  userBody: pluginSlots.chatMessage.userBody,
  messageItem: pluginSlots.chatMessage.messageItem,
  processThought: pluginSlots.chatMessage.processThought,
  processTool: pluginSlots.chatMessage.processTool,
});
watch(
  () => [
    pluginSlots.chatMessage.body,
    pluginSlots.chatMessage.actions,
    pluginSlots.chatMessage.userBody,
    pluginSlots.chatMessage.messageItem,
    pluginSlots.chatMessage.processThought,
    pluginSlots.chatMessage.processTool,
  ] as const,
  ([body, actions, userBody, messageItem, processThought, processTool]) => {
    messageSlots.body = body ?? MessageBodyDefault;
    messageSlots.actions = actions ?? MessageActionsBar;
    messageSlots.userBody = userBody;
    messageSlots.messageItem = messageItem;
    messageSlots.processThought = processThought;
    messageSlots.processTool = processTool;
  },
  { immediate: true },
);
provide(CHAT_MESSAGE_SLOTS_KEY, messageSlots);

/**
 * 主页背景装饰表面（L2 切片：本仓第一个**真实替换实现**的注册点，全仓唯一）。
 *
 * <p>优先级：用户自定义图片背景 > 插件自定义表面 > 内置令牌背景。
 * 用 shallowReactive 保证设置页换图或切换插件时表面实时响应。</p>
 */
const { hasBackground: hasBackgroundImage } = useBackgroundPreference();
const backgroundSlots = shallowReactive<{ surface: Component }>({
  surface: hasBackgroundImage.value ? ImageBackground : TokenBackground,
});
const syncBackgroundSurface = (): void => {
  backgroundSlots.surface = hasBackgroundImage.value
    ? ImageBackground
    : (pluginSlots.background.surface ?? TokenBackground);
};
watch(hasBackgroundImage, syncBackgroundSurface);
watch(() => pluginSlots.background.surface, syncBackgroundSurface, { immediate: true });
provide(BACKGROUND_SLOTS_KEY, backgroundSlots);

/**
 * 输入区插槽渲染器（合并插件槽位覆盖，未覆盖字段回落内置默认实现）。
 */
const inputSlots = shallowReactive({
  contextUsage: pluginSlots.chatInput.contextUsage ?? ChatInputContextUsage,
  modelSelector: pluginSlots.chatInput.modelSelector ?? ChatInputModelSelector,
  sendButton: pluginSlots.chatInput.sendButton ?? ChatInputSendButton,
});
watch(
  () => [pluginSlots.chatInput.contextUsage, pluginSlots.chatInput.modelSelector, pluginSlots.chatInput.sendButton] as const,
  ([contextUsage, modelSelector, sendButton]) => {
    inputSlots.contextUsage = contextUsage ?? ChatInputContextUsage;
    inputSlots.modelSelector = modelSelector ?? ChatInputModelSelector;
    inputSlots.sendButton = sendButton ?? ChatInputSendButton;
  },
  { immediate: true },
);
provide(CHAT_INPUT_SLOTS_KEY, inputSlots);

/**
 * Sidebar 插槽渲染器（合并插件槽位覆盖，未覆盖字段回落内置默认实现）。
 */
const defaultWorkspaceTree = SidebarWorkspaceTree as unknown as Component<SidebarTreeSlotProps>;
const sidebarSlots = shallowReactive({
  workspaceTree: pluginSlots.sidebar.workspaceTree ?? defaultWorkspaceTree,
  sidebarFooter: pluginSlots.sidebar.sidebarFooter ?? SidebarFooterBar,
});
watch(
  () => [pluginSlots.sidebar.workspaceTree, pluginSlots.sidebar.sidebarFooter] as const,
  ([workspaceTree, sidebarFooter]) => {
    sidebarSlots.workspaceTree = workspaceTree ?? defaultWorkspaceTree;
    sidebarSlots.sidebarFooter = sidebarFooter ?? SidebarFooterBar;
  },
  { immediate: true },
);
provide(SIDEBAR_SLOTS_KEY, sidebarSlots);

/**
 * 审批与计划卡片插槽渲染器（合并插件槽位覆盖，未覆盖字段回落内置默认实现）。
 */
const interactionCardSlots = shallowReactive({
  approvalCard: pluginSlots.interactionCard.approvalCard ?? ApprovalCard,
  planCard: pluginSlots.interactionCard.planCard ?? PlanCard,
  choiceGroup: pluginSlots.interactionCard.choiceGroup ?? ChoiceQuestionGroup,
});
watch(
  () => [pluginSlots.interactionCard.approvalCard, pluginSlots.interactionCard.planCard, pluginSlots.interactionCard.choiceGroup] as const,
  ([approvalCard, planCard, choiceGroup]) => {
    interactionCardSlots.approvalCard = approvalCard ?? ApprovalCard;
    interactionCardSlots.planCard = planCard ?? PlanCard;
    interactionCardSlots.choiceGroup = choiceGroup ?? ChoiceQuestionGroup;
  },
  { immediate: true },
);
provide(INTERACTION_CARD_SLOTS_KEY, interactionCardSlots);
</script>

<style scoped>
/* 预览面板的开合动画归面板自己（宽度过渡 + 固定宽度画布），宿主不再包 Transition：
   宿主那层配 v-show 时，v-if 一变元素就被卸载，离场动画永远播不出来。 */

.pending-queue-enter-active,
.pending-queue-leave-active {
  transition: opacity 200ms ease, transform 220ms cubic-bezier(0.22, 1, 0.36, 1);
}
.pending-queue-enter-from,
.pending-queue-leave-to {
  opacity: 0;
  transform: translateY(6px) scale(0.99);
}

.pending-item-enter-active,
.pending-item-leave-active {
  transition: opacity 180ms ease, transform 200ms cubic-bezier(0.22, 1, 0.36, 1);
}
.pending-item-move {
  transition: transform 200ms cubic-bezier(0.22, 1, 0.36, 1);
}
.pending-item-enter-from,
.pending-item-leave-to {
  opacity: 0;
  transform: translateY(4px);
}

@media (prefers-reduced-motion: reduce) {
  .pending-queue-enter-active,
  .pending-queue-leave-active,
  .pending-item-enter-active,
  .pending-item-leave-active,
  .pending-item-move {
    transition: none;
  }
}
</style>
