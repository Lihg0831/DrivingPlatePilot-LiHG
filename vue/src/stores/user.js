import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import { fetchMe } from '@/api/auth'
import { resetAlertCenterState } from '@/features/alerts/useAlertCenter'
import { resetGlobalAgentRunTracker } from '@/features/agent/useGlobalAgentRunTracker'
import { isJwtExpired } from '@/utils/jwt'
import { resetOfficialInfoCache } from '@/utils/officialInfoCache'

function readStoredToken() {
  const stored = localStorage.getItem('ydt_token') || ''
  if (stored && isJwtExpired(stored)) {
    localStorage.removeItem('ydt_token')
    return ''
  }
  return stored
}

export const useUserStore = defineStore('user', () => {
  const token = ref(readStoredToken())
  const user = ref(null)

  const roleCode = computed(() => user.value?.roleCode || '')
  const isAdmin = computed(() => roleCode.value === 'ADMIN')
  const isSchool = computed(() => roleCode.value === 'SCHOOL')
  const isCoach = computed(() => roleCode.value === 'COACH')
  const isStudent = computed(() => roleCode.value === 'STUDENT')

  function setAuth(t, u) {
    const prevId = user.value?.id ?? user.value?.userId ?? ''
    const nextId = u?.id ?? u?.userId ?? ''
    if (prevId && nextId && String(prevId) !== String(nextId)) {
      resetGlobalAgentRunTracker()
    }
    token.value = t
    user.value = u
    localStorage.setItem('ydt_token', t)
  }

  function setUser(u) {
    user.value = u
  }

  function clearAuth() {
    token.value = ''
    user.value = null
    localStorage.removeItem('ydt_token')
    resetOfficialInfoCache()
    resetGlobalAgentRunTracker()
    resetAlertCenterState()
  }

  async function loadProfile(config) {
    if (!token.value) return
    if (isJwtExpired(token.value)) {
      clearAuth()
      throw new Error('登录已过期，请重新登录')
    }
    user.value = config !== undefined ? await fetchMe(config) : await fetchMe()
  }

  return { token, user, roleCode, isAdmin, isSchool, isCoach, isStudent, setAuth, setUser, clearAuth, loadProfile }
})
