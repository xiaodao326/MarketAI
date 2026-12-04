<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import {
  Menu,
  MenuButton,
  MenuItems,
  MenuItem,
  Dialog,
  DialogPanel,
  DialogTitle,
  TransitionChild,
  TransitionRoot,
} from '@headlessui/vue'
import {
  CheckIcon,
  ChevronDownIcon,
  Cog6ToothIcon,
  PlusIcon,
  XMarkIcon,
} from '@heroicons/vue/24/outline'
import AppBadge from '@/components/ui/AppBadge.vue'
import AppButton from '@/components/ui/AppButton.vue'
import { useTeamStore } from '@/stores/team'
import { toast } from '@/utils/feedback'
import type { Team, TeamRole } from '@/types/team'

const router = useRouter()
const teamStore = useTeamStore()

const currentTeam = computed(() => teamStore.currentTeam)

function teamInitial(team: Team | null): string {
  const name = team?.name?.trim() || '团'
  return name.charAt(0).toUpperCase()
}

function roleLabel(role: TeamRole): string {
  switch (role) {
    case 'admin':
      return '管理员'
    case 'editor':
      return '编辑者'
    default:
      return '查看者'
  }
}

function roleTone(role: TeamRole): 'brand' | 'success' | 'neutral' {
  if (role === 'admin') return 'brand'
  if (role === 'editor') return 'success'
  return 'neutral'
}

async function handleSwitch(team: Team): Promise<void> {
  try {
    await teamStore.switchTeam(team.id)
  } catch (e: unknown) {
    toast.error(e instanceof Error && e.message ? e.message : '切换团队失败')
  }
}

function goSettings(): void {
  void router.push('/team/settings')
}

// ===== 创建团队弹窗 =====
const createOpen = ref(false)
const submitting = ref(false)
const createError = ref('')
const form = reactive({ name: '', description: '' })

function openCreate(): void {
  form.name = ''
  form.description = ''
  createError.value = ''
  createOpen.value = true
}

function closeCreate(): void {
  if (submitting.value) return
  createOpen.value = false
}

async function submitCreate(): Promise<void> {
  const name = form.name.trim()
  if (!name) {
    createError.value = '请输入团队名称'
    return
  }
  submitting.value = true
  createError.value = ''
  try {
    // 后端创建后会把新团队设为激活团队，刷新以重新加载该团队下的资源
    await teamStore.createTeam({
      name,
      description: form.description.trim() || undefined,
    })
    window.location.reload()
  } catch (e: unknown) {
    createError.value = e instanceof Error && e.message ? e.message : '创建团队失败'
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <Menu as="div" class="relative">
    <MenuButton
      class="flex items-center gap-2 pl-1 pr-2 py-1 rounded-md hover:bg-neutral-100 dark:hover:bg-neutral-800 transition-colors"
      title="切换团队"
    >
      <div
        class="w-7 h-7 rounded-md bg-brand-50 dark:bg-brand-500/15 border border-brand-200/60 dark:border-brand-500/30 flex items-center justify-center text-brand-600 dark:text-brand-300 text-xs font-semibold flex-shrink-0"
      >
        {{ teamInitial(currentTeam) }}
      </div>
      <span class="text-sm text-neutral-700 dark:text-neutral-200 hidden sm:block max-w-[120px] truncate">
        {{ currentTeam?.name || '选择团队' }}
      </span>
      <ChevronDownIcon class="w-3.5 h-3.5 text-neutral-400 flex-shrink-0" />
    </MenuButton>

    <transition
      enter-active-class="transition duration-150 ease-out"
      enter-from-class="transform scale-95 opacity-0"
      enter-to-class="transform scale-100 opacity-100"
      leave-active-class="transition duration-100 ease-in"
      leave-from-class="transform scale-100 opacity-100"
      leave-to-class="transform scale-95 opacity-0"
    >
      <MenuItems
        class="absolute right-0 mt-2 w-64 bg-[color:var(--color-surface-elevated)] rounded-lg shadow-overlay border border-[color:var(--color-border)] py-1.5 focus:outline-none origin-top-right z-50"
      >
        <div class="px-3 py-1.5 border-b border-[color:var(--color-border)] mb-1">
          <p class="text-[11px] uppercase tracking-wider text-neutral-400 font-medium">我的团队</p>
        </div>

        <div class="max-h-64 overflow-y-auto">
          <MenuItem
            v-for="team in teamStore.teams"
            :key="team.id"
            v-slot="{ active }"
          >
            <button
              type="button"
              :class="[
                'w-full flex items-center gap-2.5 px-3 py-2 text-left transition-colors',
                active ? 'bg-neutral-100 dark:bg-neutral-800' : '',
              ]"
              @click="handleSwitch(team)"
            >
              <div
                class="w-7 h-7 rounded-md bg-neutral-100 dark:bg-neutral-700 flex items-center justify-center text-xs font-semibold text-neutral-600 dark:text-neutral-200 flex-shrink-0"
              >
                {{ teamInitial(team) }}
              </div>
              <div class="min-w-0 flex-1">
                <p class="text-sm text-neutral-800 dark:text-neutral-100 truncate">{{ team.name }}</p>
                <p class="text-[11px] text-neutral-400">{{ team.memberCount }} 名成员</p>
              </div>
              <AppBadge :tone="roleTone(team.role)">{{ roleLabel(team.role) }}</AppBadge>
              <CheckIcon
                v-if="team.id === currentTeam?.id"
                class="w-4 h-4 text-brand-500 flex-shrink-0"
              />
            </button>
          </MenuItem>

          <p
            v-if="teamStore.teams.length === 0"
            class="px-3 py-4 text-center text-xs text-neutral-400"
          >
            暂无团队
          </p>
        </div>

        <div class="my-1 border-t border-[color:var(--color-border)]"></div>

        <MenuItem v-slot="{ active }">
          <button
            type="button"
            :class="[
              'w-full flex items-center gap-2 px-3 py-2 text-sm rounded-md mx-1 transition-colors',
              active
                ? 'bg-neutral-100 dark:bg-neutral-800 text-neutral-900 dark:text-neutral-100'
                : 'text-neutral-700 dark:text-neutral-300',
            ]"
            @click="goSettings"
          >
            <Cog6ToothIcon class="w-4 h-4" />团队设置
          </button>
        </MenuItem>
        <MenuItem v-slot="{ active }">
          <button
            type="button"
            :class="[
              'w-full flex items-center gap-2 px-3 py-2 text-sm rounded-md mx-1 transition-colors',
              active
                ? 'bg-neutral-100 dark:bg-neutral-800 text-neutral-900 dark:text-neutral-100'
                : 'text-neutral-700 dark:text-neutral-300',
            ]"
            @click="openCreate"
          >
            <PlusIcon class="w-4 h-4" />创建新团队
          </button>
        </MenuItem>
      </MenuItems>
    </transition>
  </Menu>

  <!-- 创建团队弹窗 -->
  <Teleport to="body">
    <TransitionRoot as="template" :show="createOpen">
      <Dialog as="div" class="relative z-50" @close="closeCreate">
        <TransitionChild
          as="template"
          enter="duration-150 ease-out"
          enter-from="opacity-0"
          enter-to="opacity-100"
          leave="duration-100 ease-in"
          leave-from="opacity-100"
          leave-to="opacity-0"
        >
          <div class="fixed inset-0 bg-neutral-900/60 backdrop-blur-sm" />
        </TransitionChild>

        <div class="fixed inset-0 overflow-y-auto">
          <div class="flex min-h-full items-center justify-center p-4">
            <TransitionChild
              as="template"
              enter="duration-200 ease-out"
              enter-from="opacity-0 scale-95 translate-y-2"
              enter-to="opacity-100 scale-100 translate-y-0"
              leave="duration-150 ease-in"
              leave-from="opacity-100 scale-100 translate-y-0"
              leave-to="opacity-0 scale-95 translate-y-2"
            >
              <DialogPanel
                class="relative w-full max-w-md overflow-hidden rounded-2xl border border-[color:var(--color-border)] bg-[color:var(--color-surface-elevated)] shadow-overlay"
              >
                <div class="flex items-start justify-between border-b border-[color:var(--color-border)] px-6 py-5">
                  <div>
                    <DialogTitle
                      as="h3"
                      class="text-base font-semibold text-neutral-900 dark:text-neutral-100"
                    >
                      创建新团队
                    </DialogTitle>
                    <p class="mt-0.5 text-xs text-neutral-500">创建后自动切换为当前团队</p>
                  </div>
                  <button
                    type="button"
                    class="rounded p-1 text-neutral-400 hover:bg-neutral-100 hover:text-neutral-700 dark:hover:bg-neutral-800 dark:hover:text-neutral-200"
                    aria-label="关闭"
                    @click="closeCreate"
                  >
                    <XMarkIcon class="h-5 w-5" />
                  </button>
                </div>

                <div class="space-y-4 px-6 py-5">
                  <div>
                    <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
                      团队名称 <span class="text-red-500">*</span>
                    </label>
                    <input
                      v-model="form.name"
                      type="text"
                      maxlength="100"
                      placeholder="例如：增长分析团队"
                      class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15"
                      @keyup.enter="submitCreate"
                    />
                    <p class="mt-1.5 text-xs text-neutral-400">{{ form.name.length }} / 100</p>
                  </div>

                  <div>
                    <label class="mb-1.5 block text-[13px] font-medium text-neutral-700 dark:text-neutral-300">
                      团队描述
                    </label>
                    <textarea
                      v-model="form.description"
                      rows="3"
                      maxlength="2000"
                      placeholder="简单介绍团队的目标或成员（可选）"
                      class="w-full rounded-md border border-[color:var(--color-border)] bg-[color:var(--color-surface)] px-3.5 py-2.5 text-sm focus:border-brand-500 focus:outline-none focus:ring-2 focus:ring-brand-500/15"
                    ></textarea>
                  </div>

                  <p v-if="createError" class="text-sm text-red-500">{{ createError }}</p>
                </div>

                <div
                  class="flex items-center justify-end gap-2 border-t border-[color:var(--color-border)] bg-[color:var(--color-surface-muted)]/40 px-6 py-4"
                >
                  <AppButton variant="ghost" :disabled="submitting" @click="closeCreate">
                    取消
                  </AppButton>
                  <AppButton
                    variant="gradient"
                    :loading="submitting"
                    :disabled="submitting"
                    @click="submitCreate"
                  >
                    {{ submitting ? '创建中…' : '创建团队' }}
                  </AppButton>
                </div>
              </DialogPanel>
            </TransitionChild>
          </div>
        </div>
      </Dialog>
    </TransitionRoot>
  </Teleport>
</template>
