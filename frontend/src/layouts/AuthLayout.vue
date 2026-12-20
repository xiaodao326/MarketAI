<script setup lang="ts">
import { RouterView } from 'vue-router'
import {
  CircleStackIcon,
  ChartBarIcon,
  LightBulbIcon,
  UserGroupIcon,
} from '@heroicons/vue/24/outline'
import ThemeToggle from '@/components/common/ThemeToggle.vue'

const features = [
  { icon: CircleStackIcon, label: '多源实时爬虫引擎', desc: '百度、Google、微博、知乎、Reddit、App Store 与 CSV 一体采集' },
  { icon: ChartBarIcon,    label: '市场趋势仪表盘',   desc: '搜索热度 × 社媒讨论 × 异常波动自动检测' },
  { icon: LightBulbIcon,   label: 'AI 结构化需求洞察', desc: '基于真实采集数据生成痛点、机会、风险与行动建议' },
  { icon: UserGroupIcon,   label: '用户画像与竞品矩阵', desc: '自动产出目标用户画像与竞品差异化切入点' },
]
</script>

<template>
  <div class="min-h-screen w-full bg-[color:var(--color-canvas)] text-[color:var(--color-text-primary)] relative">
    <!-- 顶部主题切换 -->
    <div class="absolute top-5 right-5 z-20">
      <ThemeToggle />
    </div>

    <div class="min-h-screen flex items-center justify-center px-4 py-10">
      <div class="w-full max-w-5xl grid lg:grid-cols-[1.05fr_1fr] rounded-2xl shadow-overlay border border-[color:var(--color-border)] overflow-hidden bg-[color:var(--color-surface-elevated)]">
        <!-- 左: 沉稳深蓝智库品牌面板 -->
        <div
          class="hidden lg:flex relative p-11 flex-col justify-between text-white overflow-hidden"
          style="background: linear-gradient(155deg, #0F172A 0%, #172554 55%, #1E3A8A 100%);"
        >
          <div class="pointer-events-none absolute -top-24 -right-24 w-72 h-72 rounded-full bg-sky-400/15 blur-3xl"></div>
          <div class="pointer-events-none absolute -bottom-28 -left-20 w-72 h-72 rounded-full bg-blue-500/15 blur-3xl"></div>

          <div class="relative">
            <div class="flex items-center gap-3 mb-10">
              <div class="w-10 h-10 rounded-xl bg-white/12 border border-white/15 flex items-center justify-center font-bold text-base tracking-tight">
                M
              </div>
              <div>
                <div class="text-xl font-bold tracking-tight">MarketAI</div>
                <div class="text-xs text-slate-300 mt-0.5">市场需求分析与数据情报平台</div>
              </div>
            </div>

            <h1 class="text-[28px] leading-[1.25] font-bold tracking-tight mb-3.5">
              从多源实时数据到<br />可落地的产品决策
            </h1>
            <p class="text-slate-300 text-sm leading-relaxed max-w-md">
              打通多平台公开爬虫采集、趋势监控与大模型结构化推演，帮助创业者与产品团队用真实市场信号验证每一个想法。
            </p>
          </div>

          <div class="relative space-y-2.5 mt-9">
            <div
              v-for="f in features"
              :key="f.label"
              class="flex items-start gap-3 p-3 rounded-xl bg-white/[0.06] border border-white/10 transition-colors hover:bg-white/[0.10]"
            >
              <div class="w-8 h-8 rounded-lg bg-sky-400/15 border border-sky-300/20 flex items-center justify-center flex-shrink-0">
                <component :is="f.icon" class="w-4 h-4 text-sky-300" />
              </div>
              <div class="min-w-0">
                <div class="text-sm font-semibold text-white">{{ f.label }}</div>
                <div class="text-xs text-slate-300 mt-0.5 leading-relaxed">{{ f.desc }}</div>
              </div>
            </div>
          </div>
        </div>

        <!-- 右: 认证表单区 -->
        <div class="bg-[color:var(--color-surface)] p-8 sm:p-10 lg:p-12 flex flex-col justify-center">
          <div class="lg:hidden mb-8 flex items-center gap-2.5">
            <div class="w-9 h-9 rounded-lg bg-brand-gradient flex items-center justify-center text-white font-bold text-sm">
              M
            </div>
            <div>
              <div class="text-base font-bold">MarketAI</div>
              <div class="text-[11px] text-neutral-500">市场需求分析与数据情报平台</div>
            </div>
          </div>
          <RouterView />
        </div>
      </div>
    </div>
  </div>
</template>
