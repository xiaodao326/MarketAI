<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import type { DataSourceItem } from '@/types/datasource'
import { datasourceApi } from '@/api/datasource'
import AppButton from '@/components/ui/AppButton.vue'
import { toast } from '@/utils/feedback'
import { XMarkIcon, EyeIcon, EyeSlashIcon, KeyIcon } from '@heroicons/vue/24/outline'

const props = defineProps<{
  source: DataSourceItem
}>()

const emit = defineEmits<{
  (e: 'close'): void
  (e: 'saved', updated: DataSourceItem): void
}>()

const FIELD_META: Record<string, { label: string; placeholder: string; secret?: boolean; hint?: string }> = {
  base_url:      { label: '接口 Base URL', placeholder: '留空使用官方默认地址' },
  live_url:      { label: '实时热榜接口 URL', placeholder: '留空使用默认实时接口' },
  archive_url:   { label: '历史快照仓库 URL', placeholder: '留空使用默认开源快照' },
  serpapi_url:   { label: 'SerpAPI 端点 URL', placeholder: 'https://serpapi.com/search.json' },
  api_key:       { label: 'API Key', placeholder: '输入新的 API Key（留空保留原值）', secret: true, hint: '服务端使用 AES-256 加密落盘' },
  bduss_token:   { label: '百度 BDUSS Cookie', placeholder: '从 index.baidu.com 浏览器 Cookie 复制 BDUSS', secret: true, hint: '配置后直抓百度指数真实每日曲线，不配置则走百度热搜公开模式' },
  bearer_token:  { label: 'Bearer Token', placeholder: 'X Developer Portal API v2 Bearer Token', secret: true, hint: '必需凭证，用于调用 /2/tweets/counts/recent' },
  client_id:     { label: 'OAuth2 Client ID', placeholder: 'Reddit App Client ID（可选）' },
  client_secret: { label: 'OAuth2 Client Secret', placeholder: 'Reddit App Client Secret（可选）', secret: true },
  cookie_token:  { label: '知乎 Cookie（可选）', placeholder: '配置后提升实时热榜抓取稳定性', secret: true },
  country:       { label: '国家/地区代码', placeholder: '如 cn / us / jp（默认 cn）' },
  geo:           { label: '地区代码 (Geo)', placeholder: '如 US / CN / SG（默认 US）' },
  subreddit:     { label: '限定 Subreddit（可选）', placeholder: '如 SaaS / startups，留空搜索全站' },
  max_file_size_mb: { label: '单文件上限 (MB)', placeholder: '50' },
}

const scope = ref<'user' | 'platform'>('user')
const syncIntervalHours = ref<number>(props.source.syncIntervalHours || 6)
const fields = reactive<Record<string, string>>({})
const revealed = reactive<Record<string, boolean>>({})
const saving = ref(false)

function initForm() {
  syncIntervalHours.value = props.source.syncIntervalHours || 6
  const keys = props.source.configFields?.length
    ? props.source.configFields
    : Object.keys(props.source.config || {})
  for (const key of keys) {
    const existing = props.source.config?.[key]
    fields[key] = existing !== undefined && existing !== null ? String(existing) : ''
  }
}

watch(() => props.source, initForm, { immediate: true })

function isSecret(key: string) {
  return FIELD_META[key]?.secret || /(_key|_token|_secret|_password)$/i.test(key)
}

async function handleSave() {
  saving.value = true
  try {
    const configPayload: Record<string, unknown> = {}
    for (const [k, v] of Object.entries(fields)) {
      const trimmed = v.trim()
      // 敏感字段若仍为脱敏占位符或留空, 不下发以免覆盖原加密密钥
      if (isSecret(k) && (!trimmed || trimmed.includes('****'))) continue
      if (trimmed) configPayload[k] = trimmed
    }

    const updated = await datasourceApi.updateConfig(props.source.code, {
      scope: scope.value,
      syncIntervalHours: syncIntervalHours.value,
      config: configPayload,
    })
    toast.success(`${props.source.name} 配置已保存`)
    emit('saved', updated)
  } catch (e: unknown) {
    toast.error(e instanceof Error ? e.message : '保存配置失败')
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <div class="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/50 backdrop-blur-xs animate-fade-in">
    <div class="w-full max-w-lg rounded-2xl bg-[color:var(--color-surface-elevated)] border border-[color:var(--color-border)] shadow-overlay overflow-hidden animate-slide-up">
      <!-- 头部 -->
      <div class="flex items-center justify-between px-6 py-4 border-b border-[color:var(--color-border)]">
        <div class="flex items-center gap-2.5">
          <div class="w-8 h-8 rounded-lg bg-brand-50 dark:bg-brand-500/15 flex items-center justify-center text-brand-600 dark:text-brand-400">
            <KeyIcon class="w-4 h-4" />
          </div>
          <div>
            <h3 class="text-base font-semibold text-neutral-900 dark:text-neutral-100">
              配置 {{ source.name }}
            </h3>
            <p class="text-xs text-neutral-500 dark:text-neutral-400">敏感凭证经 AES-256 加密存储</p>
          </div>
        </div>
        <button
          type="button"
          class="p-1.5 rounded-md text-neutral-400 hover:text-neutral-600 dark:hover:text-neutral-200 hover:bg-neutral-100 dark:hover:bg-neutral-800 transition-colors"
          @click="emit('close')"
        >
          <XMarkIcon class="w-5 h-5" />
        </button>
      </div>

      <!-- 表单体 -->
      <form class="px-6 py-5 space-y-4 max-h-[70vh] overflow-y-auto" @submit.prevent="handleSave">
        <!-- 作用域与采集周期 -->
        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <div>
            <label class="block text-xs font-medium text-neutral-700 dark:text-neutral-300 mb-1.5">配置作用域</label>
            <select v-model="scope" class="ds-input py-2">
              <option value="user">个人覆盖（仅影响当前账号）</option>
              <option value="platform">平台默认（全局生效）</option>
            </select>
          </div>
          <div v-if="source.code !== 'custom_upload'">
            <label class="block text-xs font-medium text-neutral-700 dark:text-neutral-300 mb-1.5">定时同步间隔</label>
            <select v-model.number="syncIntervalHours" class="ds-input py-2">
              <option :value="3">每 3 小时</option>
              <option :value="6">每 6 小时（推荐）</option>
              <option :value="12">每 12 小时</option>
              <option :value="24">每 24 小时</option>
              <option :value="72">每 72 小时</option>
            </select>
          </div>
        </div>

        <!-- 动态参数项 -->
        <div v-for="key in Object.keys(fields)" :key="key">
          <label class="block text-xs font-medium text-neutral-700 dark:text-neutral-300 mb-1.5">
            {{ FIELD_META[key]?.label || key }}
            <span class="font-mono text-[11px] text-neutral-400 ml-1">({{ key }})</span>
          </label>
          <div class="relative">
            <input
              v-model="fields[key]"
              :type="isSecret(key) && !revealed[key] ? 'password' : 'text'"
              :placeholder="FIELD_META[key]?.placeholder || `请输入 ${key}`"
              class="ds-input py-2 pr-10"
            />
            <button
              v-if="isSecret(key)"
              type="button"
              class="absolute right-2.5 top-1/2 -translate-y-1/2 text-neutral-400 hover:text-neutral-600 dark:hover:text-neutral-200"
              @click="revealed[key] = !revealed[key]"
            >
              <EyeSlashIcon v-if="revealed[key]" class="w-4 h-4" />
              <EyeIcon v-else class="w-4 h-4" />
            </button>
          </div>
          <p v-if="FIELD_META[key]?.hint" class="mt-1 text-[11px] text-neutral-500 dark:text-neutral-400">
            {{ FIELD_META[key].hint }}
          </p>
        </div>

        <!-- 底部按钮 -->
        <div class="flex items-center justify-end gap-2 pt-3 border-t border-[color:var(--color-border)]">
          <AppButton variant="secondary" @click="emit('close')">取消</AppButton>
          <AppButton type="submit" :loading="saving">保存配置</AppButton>
        </div>
      </form>
    </div>
  </div>
</template>
