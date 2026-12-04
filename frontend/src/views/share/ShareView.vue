<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { LockClosedIcon } from '@heroicons/vue/24/outline'
import AppButton from '@/components/ui/AppButton.vue'
import BlockRenderer from '@/components/reports/BlockRenderer.vue'
import { reportApi } from '@/api/report'
import type {
  CoverConfig,
  ReportBlock,
  ReportBlockType,
  ReportSettings,
  ShareRender,
} from '@/types/report'

const route = useRoute()

const token = computed(() => String(route.params.token ?? ''))

const share = ref<ShareRender | null>(null)
const loading = ref(true)
const error = ref('')
const passwordRequired = ref(false)
const passwordInput = ref('')
const passwordError = ref('')
const submitting = ref(false)

/** 与画布/导出保持一致的图表类 block */
const CHART_TYPES: ReportBlockType[] = ['trend_chart', 'bar_chart', 'pie_chart', 'radar']

const settings = computed<ReportSettings>(() => share.value?.settings ?? {})
const coverConfig = computed<CoverConfig>(() => share.value?.coverConfig ?? {})
const reportTitle = computed(() => share.value?.title ?? '')
const watermark = computed(() => share.value?.watermark || '由 MarketAI 生成')

const showLogo = computed(() => settings.value.showLogo !== false)
const showDataSources = computed(() => settings.value.showDataSources !== false)

/** 按 order 排序，并按 settings.showCharts 过滤图表 block */
const visibleBlocks = computed<ReportBlock[]>(() => {
  const blocks = [...(share.value?.blocks ?? [])].sort((left, right) => left.order - right.order)
  if (settings.value.showCharts === false) {
    return blocks.filter((block) => !CHART_TYPES.includes(block.type))
  }
  return blocks
})

/** publicGet 抛出的业务错误带 code 属性，用于区分密码与无效链接 */
function readErrorCode(value: unknown): number | null {
  if (typeof value === 'object' && value !== null && 'code' in value) {
    const code = (value as { code?: unknown }).code
    return typeof code === 'number' ? code : null
  }
  return null
}

async function load(password?: string): Promise<void> {
  loading.value = true
  error.value = ''
  passwordError.value = ''
  try {
    const result = await reportApi.getShare(token.value, password)
    share.value = result
    passwordRequired.value = false
    passwordInput.value = ''
  } catch (e: unknown) {
    const code = readErrorCode(e)
    if (code === 7009) {
      // 首次访问需要密码：展示密码输入，不视为错误
      passwordRequired.value = true
    } else if (code === 7010) {
      passwordRequired.value = true
      passwordError.value = '密码错误，请重新输入'
    } else if (code === 7008) {
      passwordRequired.value = false
      share.value = null
      error.value = '分享链接不存在或已关闭'
    } else {
      passwordRequired.value = false
      share.value = null
      error.value = e instanceof Error ? e.message : '报告加载失败，请稍后重试'
    }
  } finally {
    loading.value = false
  }
}

async function submitPassword(): Promise<void> {
  if (submitting.value) return
  const value = passwordInput.value.trim()
  if (!value) {
    passwordError.value = '请输入访问密码'
    return
  }
  submitting.value = true
  try {
    await load(value)
  } finally {
    submitting.value = false
  }
}

// token 变化时（含首次进入）重新加载，并清空上一份内容与密码状态
watch(
  token,
  () => {
    share.value = null
    error.value = ''
    passwordRequired.value = false
    passwordInput.value = ''
    passwordError.value = ''
    void load()
  },
  { immediate: true },
)
</script>

<template>
  <div class="min-h-screen bg-neutral-100 px-4 py-8 text-neutral-900 sm:py-12">
    <!-- 加载中 -->
    <div
      v-if="loading && !share && !passwordRequired"
      class="flex min-h-[60vh] flex-col items-center justify-center gap-3 text-sm text-neutral-500"
    >
      <svg class="h-6 w-6 animate-spin text-brand-500" viewBox="0 0 24 24" fill="none">
        <circle cx="12" cy="12" r="10" stroke="currentColor" stroke-width="3" class="opacity-25" />
        <path
          d="M4 12a8 8 0 018-8"
          stroke="currentColor"
          stroke-width="3"
          stroke-linecap="round"
        />
      </svg>
      正在加载报告…
    </div>

    <!-- 无效链接或加载失败 -->
    <div
      v-else-if="error"
      class="mx-auto flex min-h-[60vh] w-full max-w-md flex-col items-center justify-center"
    >
      <div
        class="w-full rounded-2xl border border-neutral-200 bg-white px-8 py-10 text-center shadow-sm"
      >
        <p class="text-base font-semibold text-neutral-900">无法查看该分享</p>
        <p class="mt-2 text-sm leading-relaxed text-neutral-500">{{ error }}</p>
      </div>
      <p class="mt-4 text-xs text-neutral-400">由 MarketAI 生成</p>
    </div>

    <!-- 密码校验 -->
    <div
      v-else-if="passwordRequired && !share"
      class="mx-auto flex min-h-[60vh] w-full max-w-sm flex-col items-center justify-center"
    >
      <form
        class="w-full rounded-2xl border border-neutral-200 bg-white px-8 py-10 shadow-sm"
        @submit.prevent="submitPassword"
      >
        <div class="flex flex-col items-center text-center">
          <span
            class="flex h-12 w-12 items-center justify-center rounded-full bg-brand-50 text-brand-500"
          >
            <LockClosedIcon class="h-6 w-6" />
          </span>
          <h1 class="mt-4 text-base font-semibold text-neutral-900">访问受密码保护</h1>
          <p class="mt-2 text-xs leading-relaxed text-neutral-500">
            请输入分享者设置的访问密码以查看报告
          </p>
        </div>

        <input
          v-model="passwordInput"
          type="password"
          maxlength="64"
          autocomplete="current-password"
          placeholder="请输入访问密码"
          class="mt-5 w-full rounded-md border border-neutral-200 bg-white px-3 py-2 text-sm text-neutral-700 placeholder:text-neutral-400 focus:border-brand-400 focus:outline-none focus:ring-2 focus:ring-brand-500/15"
        >
        <p v-if="passwordError" class="mt-2 text-xs text-red-500">{{ passwordError }}</p>

        <AppButton
          type="submit"
          block
          class="mt-4"
          :loading="submitting"
          :disabled="submitting"
        >
          查看报告
        </AppButton>
      </form>
      <p class="mt-4 text-xs text-neutral-400">由 MarketAI 生成</p>
    </div>

    <!-- 只读 A4 报告 -->
    <div v-else-if="share" class="mx-auto w-[794px] max-w-full">
      <div class="flex min-h-[1123px] flex-col bg-white p-8 shadow-xl sm:p-12">
        <!-- 顶部水印 -->
        <div
          class="mb-8 flex flex-shrink-0 items-center justify-between border-b border-neutral-100 pb-3 text-[11px] text-neutral-400"
        >
          <span>{{ watermark }}</span>
          <span>只读分享</span>
        </div>

        <div class="flex flex-1 flex-col gap-4">
          <BlockRenderer
            v-for="block in visibleBlocks"
            :key="block.id"
            :block="block"
            :editable="false"
            :use-demo-data="false"
            :report-title="reportTitle"
            :cover-config="coverConfig"
            :show-logo="showLogo"
            :show-data-sources="showDataSources"
          />

          <div
            v-if="visibleBlocks.length === 0"
            class="flex min-h-[240px] items-center justify-center rounded-xl border border-dashed border-neutral-200 text-sm text-neutral-400"
          >
            暂无内容
          </div>
        </div>

        <!-- 底部水印 -->
        <p class="mt-8 flex-shrink-0 border-t border-neutral-100 pt-3 text-center text-[11px] text-neutral-400">
          {{ watermark }}
        </p>
      </div>
    </div>
  </div>
</template>
