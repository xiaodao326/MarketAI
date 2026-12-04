import { defineStore } from 'pinia'
import { ref } from 'vue'
import type { Report } from '@/types/report'

/**
 * 报告编辑状态：只保存报告元信息与保存状态，
 * blocks、历史栈、防抖保存统一由 useReportEditor 管理。
 */
export const useReportStore = defineStore('report', () => {
  const currentReport = ref<Report | null>(null)
  const isDirty = ref(false)
  const isSaving = ref(false)
  const lastSavedAt = ref<number | null>(null)
  const saveError = ref<string | null>(null)

  /** 载入报告时写入，视为已保存的干净状态 */
  function setReport(report: Report): void {
    currentReport.value = report
    lastSavedAt.value = Date.now()
    isDirty.value = false
    saveError.value = null
  }

  /** 保存成功后写入，记录保存时间并清除脏标记 */
  function applySaved(report: Report): void {
    currentReport.value = report
    lastSavedAt.value = Date.now()
    isDirty.value = false
    saveError.value = null
  }

  function markDirty(): void {
    isDirty.value = true
  }

  function setSaving(value: boolean): void {
    isSaving.value = value
  }

  function setSaveError(message: string | null): void {
    saveError.value = message
  }

  function reset(): void {
    currentReport.value = null
    isDirty.value = false
    isSaving.value = false
    lastSavedAt.value = null
    saveError.value = null
  }

  return {
    currentReport,
    isDirty,
    isSaving,
    lastSavedAt,
    saveError,
    setReport,
    applySaved,
    markDirty,
    setSaving,
    setSaveError,
    reset,
  }
})
