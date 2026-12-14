/*
 * Copyright 2026 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

<template>
	<v-app id="app">
		<v-main>
			<BaseDrawer v-model="drawer" :drawer-width="248">
				<template #drawer>
					<div class="d-flex flex-column h-100">
						<div class="pa-4 divider-line--bottom">
							<div class="d-flex align-center mb-4">
								<v-avatar color="secondary" size="32" class="mr-3 rounded-lg">
									<v-icon icon="mdi-robot" color="white" size="20" />
								</v-avatar>
								<div>
									<div class="text-subtitle-2 font-weight-semibold text-high-emphasis">
										Spring AI Alibaba
									</div>
									<div class="text-caption font-weight-bold brand-subtitle">
										DATA AGENT
									</div>
								</div>
							</div>

							<div class="agent-switcher-box">
								<p class="text-caption mb-2 nav-label">当前选择智能体</p>
								<v-select
									v-model="selectedAgentId"
									:items="agentOptions"
									item-title="title"
									item-value="value"
									variant="outlined"
									density="compact"
									hide-details
									placeholder="请选择智能体"
									class="agent-switcher"
									menu-icon="mdi-chevron-down"
									:menu-props="{
										contentClass: 'agent-switcher-menu',
										offset: [0, 8],
									}"
									@update:model-value="handleAgentSwitch"
								>
									<template #selection="{ item }">
										<div
											class="agent-option agent-option--selection d-flex align-center w-100"
										>
											<v-avatar size="24" class="mr-2 agent-avatar">
												<v-img
													v-if="item.raw.avatar"
													:src="item.raw.avatar"
													cover
												/>
												<v-icon v-else icon="mdi-robot" size="14" color="secondary" />
											</v-avatar>
											<div class="agent-option__text">
												<div
													class="agent-option__title agent-option__title--active"
												>
													{{ item.raw.title }}
												</div>
												<div v-if="item.raw.subtitle" class="agent-option__subtitle">
													{{ item.raw.subtitle }}
												</div>
											</div>
										</div>
									</template>
									<template #item="{ props, item }">
										<v-list-item
											v-bind="props"
											:title="undefined"
											:subtitle="undefined"
											class="agent-option"
											:class="{
												'agent-option--active': item.raw.value === selectedAgentId,
											}"
										>
											<template #prepend>
												<v-avatar size="28" class="mr-2 agent-avatar">
													<v-img
														v-if="item.raw.avatar"
														:src="item.raw.avatar"
														cover
													/>
													<v-icon v-else icon="mdi-robot" size="15" color="secondary" />
												</v-avatar>
											</template>
											<v-list-item-title class="agent-option__title">{{
												item.raw.title
											}}</v-list-item-title>
											<v-list-item-subtitle
												v-if="item.raw.subtitle"
												class="agent-option__subtitle"
											>
												<span class="agent-tags-text">{{
													item.raw.subtitle
												}}</span>
											</v-list-item-subtitle>
											<template #append>
												<v-icon
													v-if="item.raw.value === selectedAgentId"
													icon="mdi-check"
													color="secondary"
													size="16"
												/>
											</template>
										</v-list-item>
									</template>
								</v-select>
							</div>
						</div>

						<v-list
							v-model:opened="openedGroups"
							density="compact"
							nav
							class="nav-list flex-grow-1 px-3 py-1 custom-scrollbar bg-transparent"
						>
							<v-list-item
								prepend-icon="mdi-chat-processing-outline"
								title="数据问答"
								:active="isActive('/chat')"
								class="rounded-lg mb-1 navigation-item"
								@click="navigateToPath('/chat')"
							/>
							<!-- <v-list-item
								prepend-icon="mdi-chart-box-outline"
								:active="isActive('/dashboard')"
								class="rounded-lg mb-1 navigation-item"
								color="primary"
								title="数据看板"
								@click="navigateToPath('/dashboard')"
							/> -->
							<v-list-item
								prepend-icon="mdi-auto-fix"
								title="提示词配置"
								:active="isActive('/prompt-config')"
								class="rounded-lg mb-1 navigation-item"
								@click="navigateToPath('/prompt-config')"
							/>

							<v-list-group value="knowledge">
								<template #activator="{ props }">
									<v-list-item v-bind="props" title="知识库管理" class="nav-group-title" />
								</template>
								<v-list-item
									prepend-icon="mdi-book-open-variant"
									title="业务知识配置"
									:active="isActive('/knowledge/business')"
									density="compact"
									class="rounded-lg mb-1 navigation-sub-item"
									@click="navigateToPath('/knowledge/business')"
								/>
								<v-list-item
									prepend-icon="mdi-brain"
									title="智能体知识库"
									:active="isActive('/knowledge/agents')"
									density="compact"
									class="rounded-lg mb-1 navigation-sub-item"
									@click="navigateToPath('/knowledge/agents')"
								/>
								<v-list-item
									prepend-icon="mdi-vector-intersection"
									title="语义模型配置"
									:active="isActive('/knowledge/semantic-models')"
									density="compact"
									class="rounded-lg mb-1 navigation-sub-item"
									@click="navigateToPath('/knowledge/semantic-models')"
								/>
							</v-list-group>

							<v-list-group value="system">
								<template #activator="{ props }">
									<v-list-item v-bind="props" title="通用设置" class="nav-group-title" />
								</template>
								<v-list-item
									prepend-icon="mdi-robot-outline"
									title="智能体管理"
									:active="isActive('/system/agents')"
									density="compact"
									class="rounded-lg mb-1 navigation-sub-item"
									@click="navigateToPath('/system/agents')"
								/>
								<v-list-item
									prepend-icon="mdi-database-refresh-outline"
									title="数据连接"
									:active="isActive('/system/data-sources')"
									density="compact"
									class="rounded-lg mb-1 navigation-sub-item"
									@click="navigateToPath('/system/data-sources')"
								/>
								<v-list-item
									prepend-icon="mdi-cpu-64-bit"
									title="模型配置"
									:active="isActive('/system/model-config')"
									density="compact"
									class="rounded-lg mb-1 navigation-sub-item"
									@click="navigateToPath('/system/model-config')"
								/>
							</v-list-group>
						</v-list>

						<div class="pa-3 divider-line--top">
							<v-btn
								block
								variant="outlined"
								color="grey-darken-1"
								prepend-icon="mdi-plus"
								class="new-agent-btn"
								@click="navigateToPath('/agent/new')"
							>
								新建智能体
							</v-btn>
						</div>

						<!-- <div class="pa-2 border-t border-white/5">
							<v-list-item class="rounded-lg navigation-item logout-item" color="red-lighten-2" @click="logout">
								<template #prepend>
									<v-avatar size="24" color="grey-darken-3"><v-icon icon="mdi-account" size="14" color="white" /></v-avatar>
								</template>
								<v-list-item-title class="text-caption font-weight-bold ms-2">root</v-list-item-title>
								<template #append><v-icon icon="mdi-logout" size="24" color="red" /></template>
							</v-list-item>
						</div> -->
					</div>
				</template>

				<template #header="{ toggle, isOpen }">
					<v-btn icon variant="text" size="small" class="mr-2" @click="toggle">
						<v-icon :icon="isOpen ? 'mdi-menu-open' : 'mdi-menu'" />
					</v-btn>
					<div class="text-subtitle-1 font-weight-semibold text-high-emphasis">
						{{ currentRouteTitle }}
					</div>
					<v-spacer />
					<v-chip size="small" variant="tonal" color="secondary" class="font-weight-medium">
						Alibaba Edition
					</v-chip>
				</template>

				<slot />
			</BaseDrawer>
		</v-main>

		<ConfirmDialog
			v-model="dialogState.isVisible"
			:title="dialogState.title"
			:message="dialogState.message"
			:prepend-icon="dialogState.icon"
			:confirm-text="dialogState.confirmText"
			@confirm="handleGlobalConfirm"
		/>
		<Tip />
	</v-app>
</template>

<script setup lang="ts">
import BaseDrawer from '../components/BaseDrawer/index.vue';
import agentService from '~/services/agent/index';
import modelConfigService from '~/services/modelConfig/index';
import { useDisplay } from 'vuetify';

const { dialogState, handleGlobalConfirm } = useConfirm();
const drawer = ref(true);
const { mobile } = useDisplay();
const router = useRouter();
const route = useRoute();
// 默认都展开
const openedGroups = ref(['knowledge', 'system']);

// 侧边栏随屏幕宽度同步：窄屏收起，回到宽屏时重新展开
watch(
	mobile,
	(isMobile) => {
		drawer.value = !isMobile;
	},
	{ immediate: true },
);

type DrawerAgentOption = {
	id: number;
	name: string;
	title: string;
	value: number;
	subtitle: string;
	avatar?: string;
	tags?: string;
};

const agents = ref<DrawerAgentOption[]>([]);
const selectedAgentId = ref<number | undefined>(undefined);
const globalChatModelName = ref('');

const routeTitleMap: Record<string, string> = {
	'/chat': '数据问答',
	'/dashboard': '数据看板',
	'/prompt-config': '提示词配置',
	'/knowledge/business': '业务知识配置',
	'/knowledge/agents': '智能体知识库',
	'/knowledge/semantic-models': '语义模型配置',
	'/system/data-sources': '数据连接',
	'/system/agents': '智能体管理',
	'/system/model-config': '模型配置',
	'/system/settings': '通用设置',
	'/agent/new': '新建智能体',
};

const agentOptions = computed(() => agents.value);

const currentRouteTitle = computed(() => {
	if (route.path.startsWith('/agent/') && route.path !== '/agent/new') {
		return '智能体详情';
	}
	return routeTitleMap[route.path] || 'Data Agent';
});

function parseRouteAgentId() {
	const pathId = Number(route.params.id);
	if (
		route.path.startsWith('/agent/') &&
		route.path !== '/agent/new' &&
		Number.isFinite(pathId) &&
		pathId > 0
	) {
		return pathId;
	}
	const queryId = Number(route.query.agentId);
	if (Number.isFinite(queryId) && queryId > 0) {
		return queryId;
	}
	return undefined;
}

function getQueryWithAgentId(agentId?: number) {
	const query: Record<string, string> = {};
	Object.keys(route.query).forEach((key) => {
		const value = route.query[key];
		if (key === 'agentId') return;
		if (Array.isArray(value)) {
			if (value[0]) query[key] = String(value[0]);
		} else if (value !== undefined) {
			query[key] = String(value);
		}
	});
	if (agentId) query.agentId = String(agentId);
	return query;
}

function applyAgentToCurrentRoute(agentId: number, replace = false) {
	if (route.path === '/agent/new') return;
	const target =
		route.path.startsWith('/agent/') && route.path !== '/agent/new'
			? { path: `/agent/${agentId}` }
			: { path: route.path, query: getQueryWithAgentId(agentId) };
	if (replace) {
		router.replace(target);
	} else {
		router.push(target);
	}
}

function navigateToPath(path: string) {
	if (path === '/agent/new') {
		if (route.path !== path) router.push({ path });
		return;
	}
	if (
		route.path === path &&
		path.startsWith('/agent/') &&
		selectedAgentId.value
	) {
		return;
	}
	if (selectedAgentId.value) {
		if (path.startsWith('/agent/') && path !== '/agent/new') {
			router.push({ path: `/agent/${selectedAgentId.value}` });
			return;
		}
		router.push({ path, query: { agentId: String(selectedAgentId.value) } });
		return;
	}
	router.push({ path });
}

function handleAgentSwitch(value: number | string | undefined) {
	const id = Number(value);
	if (!Number.isFinite(id) || id <= 0) return;
	selectedAgentId.value = id;
	applyAgentToCurrentRoute(id);
}

const isActive = (path: string) => route.path === path;

async function loadGlobalModelName() {
	try {
		const configs = await modelConfigService.list();
		const activeChat = configs.find(
			(item) => item.modelType === 'CHAT' && item.isActive,
		);
		globalChatModelName.value = activeChat?.modelName || '';
	} catch (e) {
		console.error('Failed to load global model name', e);
	}
}

async function loadAgents() {
	const list = await agentService.list();
	agents.value = list
		.filter((item) => item.id !== undefined && item.id > 0)
		.map((item) => {
			const raw = item as unknown as Record<string, unknown>;
			return {
				id: item.id as number,
				name: item.name || `Agent ${item.id}`,
				title: item.name || `Agent ${item.id}`,
				value: item.id as number,
				subtitle: typeof raw.tags === 'string' ? raw.tags : '',
				avatar: typeof raw.avatar === 'string' ? raw.avatar : undefined,
				tags: typeof raw.tags === 'string' ? raw.tags : '',
			};
		});
}

function syncSelectedFromRoute() {
	const routeAgentId = parseRouteAgentId();
	if (routeAgentId && agents.value.some((item) => item.id === routeAgentId)) {
		selectedAgentId.value = routeAgentId;
	}
}

onMounted(async () => {
	await loadGlobalModelName();
	await loadAgents();
	syncSelectedFromRoute();
	const firstAgent = agents.value[0];
	if (!selectedAgentId.value && firstAgent?.id) {
		selectedAgentId.value = firstAgent.id;
		applyAgentToCurrentRoute(selectedAgentId.value, true);
	}
});

watch(
	() => route.fullPath,
	() => {
		syncSelectedFromRoute();
	},
);
</script>

<style scoped>
.brand-subtitle {
	font-size: 10px;
	letter-spacing: 1.2px;
	color: var(--da-text-3);
}

.nav-label {
	color: var(--da-text-3);
	font-weight: 500;
}

.divider-line--bottom {
	border-bottom: 1px solid var(--da-border);
}

.divider-line--top {
	border-top: 1px solid var(--da-border);
}

.agent-switcher :deep(.v-field) {
	background: #ffffff;
	border-radius: var(--da-radius-lg);
}

.agent-switcher :deep(.v-field__input),
.agent-switcher :deep(.v-field-label) {
	color: var(--da-text-1);
	font-size: 13px;
}

.agent-switcher :deep(.v-icon) {
	color: var(--da-text-3);
}

.agent-avatar {
	background: var(--da-gray-3);
}

:deep(.agent-switcher-menu) {
	background: #ffffff !important;
	border: 1px solid var(--da-border) !important;
	border-radius: 10px !important;
	box-shadow: var(--da-shadow-lg);
	overflow: hidden;
}

:deep(.agent-switcher-menu .v-list) {
	background: transparent !important;
	padding: 4px !important;
}

:deep(.agent-switcher-menu .v-list-item) {
	border-radius: var(--da-radius-lg) !important;
	margin-bottom: 2px !important;
	min-height: 44px !important;
}

:deep(.agent-switcher-menu .v-list-item:hover) {
	background: var(--da-hover) !important;
}

:deep(.agent-switcher-menu .agent-option--active) {
	background: var(--da-gray-3) !important;
}

.agent-option__text {
	min-width: 0;
	flex: 1;
}

.agent-option__title {
	font-size: 13px;
	line-height: 1.2;
	font-weight: 600;
	white-space: nowrap;
	overflow: hidden;
	text-overflow: ellipsis;
	max-width: 170px;
	color: var(--da-text-1);
}

.agent-option__title--active {
	color: var(--da-text-1);
}

.agent-option__subtitle {
	font-size: 10px;
	line-height: 1.2;
	white-space: nowrap;
	overflow: hidden;
	text-overflow: ellipsis;
	max-width: 170px;
	margin-top: 2px;
}

.agent-tags-text {
	background: var(--da-gray-3);
	color: var(--da-text-2);
	padding: 1px 6px;
	border-radius: var(--da-radius-sm);
	font-size: 10px;
}

.agent-option--selection .agent-option__title {
	max-width: 145px;
}

.agent-option--selection .agent-option__subtitle {
	max-width: 145px;
}

.navigation-item {
	--v-list-item-padding-start: 10px;
	--v-list-item-min-height: 38px;
}

.navigation-sub-item {
	--v-list-item-padding-start: 24px;
	--v-list-item-min-height: 38px;
}

.nav-list :deep(.v-list-item) {
	/* 悬停与选中的底色由下面的规则自己画，关掉 Vuetify 默认的灰色蒙层 */
	--v-hover-opacity: 0;
	--v-activated-opacity: 0;
	min-height: 38px !important;
	margin-bottom: 2px;
	color: var(--da-text-2);
}

.nav-list :deep(.v-list-item__prepend > .v-icon) {
	color: var(--da-text-3);
	opacity: 1;
}

.nav-list :deep(.v-list-item:hover) {
	background: var(--da-hover);
}

.nav-list :deep(.v-list-item.v-list-item--active) {
	background: #ffffff;
	color: var(--da-text-1);
	box-shadow: var(--da-shadow-sm);
}

.nav-list :deep(.v-list-item.v-list-item--active .v-icon) {
	color: var(--da-accent);
}

.nav-list :deep(.v-list-item-title) {
	font-size: 13.5px;
	font-weight: 500;
	letter-spacing: 0;
}

.nav-list :deep(.v-list-item--active .v-list-item-title) {
	font-weight: 600;
}

.nav-group-title {
	--v-list-item-padding-start: 10px;
	margin-top: 8px;
}

.nav-group-title:hover {
	background: transparent !important;
}

.nav-group-title :deep(.v-list-item-title) {
	font-size: 12px;
	font-weight: 500;
	color: var(--da-text-3);
}

.nav-group-title :deep(.v-icon) {
	color: var(--da-text-4);
}

.custom-scrollbar::-webkit-scrollbar {
	width: 4px;
}

.custom-scrollbar::-webkit-scrollbar-track {
	background: transparent;
}

.custom-scrollbar::-webkit-scrollbar-thumb {
	background: rgba(0, 0, 0, 0.12);
	border-radius: 4px;
}

.custom-scrollbar::-webkit-scrollbar-thumb:hover {
	background: rgba(0, 0, 0, 0.24);
}

:deep(.v-list-group__items .v-list-item) {
	padding-inline-start: 8px !important;
}

:deep(.v-list-item__spacer) {
	width: 12px !important;
}

.new-agent-btn {
	text-transform: none;
	letter-spacing: 0;
	font-size: 13px;
	font-weight: 500;
	border-color: var(--da-border-strong);
	background: #ffffff;
}

.new-agent-btn:hover {
	background: var(--da-gray-1);
}
</style>
