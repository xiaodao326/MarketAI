<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { v2get, v2post, v2put, post } from '@/api/request'
import { useTeamStore } from '@/stores/team'
import { useUserStore } from '@/stores/user'
import { toast } from '@/utils/feedback'
import type { TestResult, UserDataSource } from '@/types/datasource'
import {
  KeyIcon,
  ArrowTopRightOnSquareIcon,
  ShieldCheckIcon,
  ChevronDownIcon,
  ChevronUpIcon,
} from '@heroicons/vue/24/outline'
import AppButton from '@/components/ui/AppButton.vue'

const props = withDefaults(
  defineProps<{
    projectId: number
    defaultExpanded?: boolean
  }>(),
  {
    defaultExpanded: false,
  },
)
const emit = defineEmits<{ refresh: [] }>()

const teamStore = useTeamStore()
const userStore = useUserStore()

const loading = ref(false)
const loadingStatus = ref(true)
const testing = ref(false)
const expanded = ref(props.defaultExpanded)
const configured = ref(false)
const cookie = ref('')
const cipherText = ref('')

/** 采集按团队 owner 解析配置，非 owner 提交的 Cookie 不会生效 */
const isOwner = computed(
  () =>
    !!teamStore.currentTeam &&
    teamStore.currentTeam.ownerUserId === userStore.userInfo?.userId,
)

async function loadStatus(): Promise<void> {
  loadingStatus.value = true
  try {
    await teamStore.ensureReady()
    const list = await v2get<UserDataSource[]>('/datasources/my')
    const baidu = list.find((item) => item.code === 'baidu_index')
    configured.value = !!baidu?.customConfig?.baidu_cookie_secret
  } catch {
    configured.value = false
  } finally {
    loadingStatus.value = false
  }
}

async function submit(): Promise<void> {
  if (!cookie.value.trim()) {
    toast.warning('请至少填写百度 Cookie（或 BDUSS 值）')
    return
  }
  loading.value = true
  try {
    const customConfig: Record<string, string> = {
      baidu_cookie_secret: cookie.value.trim(),
    }
    if (cipherText.value.trim()) {
      customConfig.baidu_cipher_token = cipherText.value.trim()
    }
    await v2put('/datasources/baidu_index/my', { customConfig })
    testing.value = true
    const result = await v2post<TestResult>('/datasources/baidu_index/my/test')
    if (!result.healthy) {
      toast.error(
        result.message ||
          '百度指数接口校验未通过（部分账号需同时从 SearchApi/index 请求头复制 Cipher-Text），已保留公开搜索联想采集',
      )
      return
    }
    configured.value = true
    cookie.value = ''
    cipherText.value = ''
    expanded.value = false
    toast.success('凭据校验通过，正在采集真实百度指数曲线')
    await post<string>(`/datasource/collect/${props.projectId}`)
    window.setTimeout(() => emit('refresh'), 4500)
  } catch (e: unknown) {
    toast.error(e instanceof Error ? e.message : '保存或校验失败')
  } finally {
    testing.value = false
    loading.value = false
  }
}

onMounted(loadStatus)
</script>

<template>
  <div class="mb-5 rounded-xl border border-brand-200/80 bg-brand-50/45 dark:border-brand-500/25 dark:bg-brand-500/10">
    <!-- 紧凑折叠栏：默认不占首屏空间 -->
    <div class="px-4 py-2.5 flex flex-wrap items-center justify-between gap-3">
      <div class="flex items-center gap-2.5 min-w-0 flex-1">
        <ShieldCheckIcon
          v-if="configured"
          class="h-4 w-4 flex-shrink-0 text-emerald-600 dark:text-emerald-400"
        />
        <KeyIcon
          v-else
          class="h-4 w-4 flex-shrink-0 text-brand-600 dark:text-brand-400"
        />
        <p class="text-xs text-neutral-700 dark:text-neutral-200 truncate">
          <template v-if="loadingStatus">正在检查百度指数凭据状态…</template>
          <template v-else-if="configured">
            <span class="font-medium text-emerald-700 dark:text-emerald-300">已接入百度精确指数凭据</span>
            <span class="text-neutral-500 dark:text-neutral-400">（AES-256 脱敏保存）</span>
          </template>
          <template v-else>
            <span class="font-medium">当前使用公开搜索联想采集</span>
            <span class="text-neutral-500 dark:text-neutral-400"> · 配置百度 BDUSS 可升级为官方精确搜索指数日曲线</span>
          </template>
        </p>
      </div>

      <button
        v-if="!loadingStatus"
        type="button"
        class="inline-flex items-center gap-1 px-2.5 py-1 rounded-md text-xs font-medium text-brand-700 dark:text-brand-300 hover:bg-brand-100/70 dark:hover:bg-brand-500/20 transition-colors flex-shrink-0"
        @click="expanded = !expanded"
      >
        <span>{{ expanded ? '收起配置' : (configured ? '更新凭据' : '配置 BDUSS') }}</span>
        <ChevronUpIcon v-if="expanded" class="w-3.5 h-3.5" />
        <ChevronDownIcon v-else class="w-3.5 h-3.5" />
      </button>
    </div>

    <!-- 展开后的凭据指引与表单 -->
    <div
      v-if="expanded && !loadingStatus"
      class="px-4 pb-4 pt-3 border-t border-brand-200/70 dark:border-brand-500/20"
    >
      <p
        v-if="!isOwner"
        class="rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-700 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300"
      >
        当前账号不是团队所有者。采集按团队所有者解析数据源配置，请让所有者登录后提交 BDUSS。
      </p>

      <div v-else class="space-y-3">
        <ol class="list-decimal space-y-1 pl-4 text-xs leading-relaxed text-neutral-600 dark:text-neutral-300">
          <li>
            打开
            <a
              href="https://index.baidu.com"
              target="_blank"
              rel="noopener noreferrer"
              class="inline-flex items-center gap-0.5 text-brand-600 underline underline-offset-2 dark:text-brand-300"
            >
              百度指数 <ArrowTopRightOnSquareIcon class="h-3 w-3" />
            </a>
            登录账号，并<strong>搜索任意词（如「人工智能」）进入趋势图页</strong>。
          </li>
          <li>
            <strong>获取 BDUSS</strong>：按 F12 → <strong>Application（应用）→ Cookies → <code>https://index.baidu.com</code></strong>，复制 <code>BDUSS</code> 的 Value 粘贴至下方。
          </li>
          <li>
            <strong>Cipher-Text（可选）</strong>：若仅 BDUSS 校验失败，在趋势图页按 F12 → Network → Fetch/XHR → 筛选 <code>SearchApi/index</code> → 刷新页面，复制 Request Headers 中的 <code>Cipher-Text</code>。
          </li>
        </ol>

        <div class="grid gap-3 sm:grid-cols-2">
          <label class="block">
            <span class="text-[11px] font-medium text-neutral-600 dark:text-neutral-300">BDUSS 或完整 Cookie（必填）</span>
            <textarea
              v-model="cookie"
              rows="2"
              autocomplete="off"
              spellcheck="false"
              placeholder="直接粘贴 BDUSS 值，或包含 BDUSS=... 的完整 Cookie"
              class="mt-1 w-full resize-none rounded-lg border border-neutral-200 bg-white px-2.5 py-2 font-mono text-[11px] text-neutral-800 focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15 dark:border-neutral-700 dark:bg-neutral-800 dark:text-neutral-100"
            />
          </label>
          <label class="block">
            <span class="text-[11px] font-medium text-neutral-600 dark:text-neutral-300">Cipher-Text（可选）</span>
            <textarea
              v-model="cipherText"
              rows="2"
              autocomplete="off"
              spellcheck="false"
              placeholder="仅在 SearchApi/index 请求头中出现，可先留空"
              class="mt-1 w-full resize-none rounded-lg border border-neutral-200 bg-white px-2.5 py-2 font-mono text-[11px] text-neutral-800 focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15 dark:border-neutral-700 dark:bg-neutral-800 dark:text-neutral-100"
            />
          </label>
        </div>

        <div class="flex items-center gap-2.5">
          <AppButton size="sm" :disabled="loading" @click="submit">
            {{ loading ? '校验中…' : '测试并保存' }}
          </AppButton>
          <button
            type="button"
            class="text-xs text-neutral-500 hover:text-neutral-700 dark:text-neutral-400 dark:hover:text-neutral-200"
            @click="expanded = false"
          >
            收起
          </button>
          <span v-if="testing" class="text-[11px] text-neutral-400">正在请求百度指数校验…</span>
        </div>
      </div>
    </div>
  </div>
</template>
