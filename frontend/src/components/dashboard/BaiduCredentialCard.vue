<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { v2get, v2post, v2put, post } from '@/api/request'
import { useTeamStore } from '@/stores/team'
import { useUserStore } from '@/stores/user'
import { toast } from '@/utils/feedback'
import type { TestResult, UserDataSource } from '@/types/datasource'
import { KeyIcon, ArrowTopRightOnSquareIcon, ShieldCheckIcon } from '@heroicons/vue/24/outline'
import AppButton from '@/components/ui/AppButton.vue'

const props = defineProps<{ projectId: number }>()
const emit = defineEmits<{ refresh: [] }>()

const teamStore = useTeamStore()
const userStore = useUserStore()

const loading = ref(false)
const loadingStatus = ref(true)
const testing = ref(false)
const showForm = ref(false)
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
    showForm.value = false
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
  <div
    class="mb-6 rounded-xl border border-brand-200 bg-brand-50/50 p-4 dark:border-brand-500/30 dark:bg-brand-500/10"
  >
    <div class="flex items-start gap-3">
      <KeyIcon class="mt-0.5 h-5 w-5 flex-shrink-0 text-brand-500 dark:text-brand-400" />
      <div class="min-w-0 flex-1">
        <p class="text-sm font-semibold text-neutral-800 dark:text-neutral-100">
          接入真实搜索指数（百度指数）
        </p>
        <p class="mt-1 text-xs leading-relaxed text-neutral-500 dark:text-neutral-400">
          未配置登录态时，系统会自动通过百度公开搜索联想与多平台公开源采集真实热度；
          配置百度指数 BDUSS 后可升级为官方精确搜索指数日曲线（后端 AES-256 加密保存）。
        </p>

        <div v-if="loadingStatus" class="mt-3 text-xs text-neutral-400">正在检查配置…</div>

        <template v-else>
          <p
            v-if="!isOwner"
            class="mt-3 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-700 dark:border-amber-500/30 dark:bg-amber-500/10 dark:text-amber-300"
          >
            当前账号不是团队所有者。采集按团队所有者解析数据源配置，请让所有者登录后提交 Cookie。
          </p>

          <p
            v-else-if="configured && !showForm"
            class="mt-3 flex flex-wrap items-center gap-2 text-xs text-emerald-600 dark:text-emerald-300"
          >
            <ShieldCheckIcon class="h-4 w-4" />
            已配置百度指数凭据（脱敏保存）。
            <button
              type="button"
              class="text-brand-600 underline underline-offset-2 dark:text-brand-300"
              @click="showForm = true"
            >
              更新凭据
            </button>
          </p>

          <div v-if="isOwner && (showForm || !configured)" class="mt-3">
            <ol class="list-decimal space-y-1 pl-4 text-xs leading-relaxed text-neutral-500 dark:text-neutral-400">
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
                登录账号，并<strong>在搜索框输入任意词（如「人工智能」）回车进入趋势图页</strong>（首页不会发出指数请求）。
              </li>
              <li>
                <strong>获取 BDUSS（最简方式）</strong>：按 F12 → <strong>Application（应用）→ Cookies → <code>https://index.baidu.com</code></strong>，找到名称为 <code>BDUSS</code> 的行，双击复制其 Value 粘贴到左侧即可。
              </li>
              <li>
                <strong>获取 Cipher-Text（可选，若仅 BDUSS 校验失败时补充）</strong>：在趋势图页按 F12 → <strong>Network → Fetch/XHR</strong> → 筛选 <code>SearchApi/index</code> → 刷新页面 → 在该请求的 Request Headers 中复制 <code>Cipher-Text</code>。
              </li>
            </ol>

            <div class="mt-3 grid gap-2 sm:grid-cols-2">
              <label class="block">
                <span class="text-[11px] font-medium text-neutral-600 dark:text-neutral-300">BDUSS 或完整 Cookie（必填）</span>
                <textarea
                  v-model="cookie"
                  rows="3"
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
                  rows="3"
                  autocomplete="off"
                  spellcheck="false"
                  placeholder="仅在 SearchApi/index 请求头中出现，可先留空"
                  class="mt-1 w-full resize-none rounded-lg border border-neutral-200 bg-white px-2.5 py-2 font-mono text-[11px] text-neutral-800 focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15 dark:border-neutral-700 dark:bg-neutral-800 dark:text-neutral-100"
                />
              </label>
            </div>

            <div class="mt-3 flex items-center gap-2">
              <AppButton size="sm" :disabled="loading" @click="submit">
                {{ loading ? '校验中…' : '测试并保存' }}
              </AppButton>
              <button
                v-if="showForm && configured"
                type="button"
                class="text-xs text-neutral-500 hover:text-neutral-700 dark:text-neutral-400 dark:hover:text-neutral-200"
                @click="showForm = false"
              >
                取消
              </button>
              <span v-if="testing" class="text-[11px] text-neutral-400">正在请求百度指数校验…</span>
            </div>
          </div>
        </template>
      </div>
    </div>
  </div>
</template>
