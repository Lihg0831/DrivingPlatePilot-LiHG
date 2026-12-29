import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import * as authApi from '@/api/auth'
import { resetAlertCenterState } from '@/features/alerts/useAlertCenter'
import { resetGlobalAgentRunTracker } from '@/features/agent/useGlobalAgentRunTracker'
import { isJwtExpired } from '@/utils/jwt'
import { resetOfficialInfoCache } from '@/utils/officialInfoCache'

const ACCESS_TOKEN_KEY = 'ydt_token'
const REFRESH_TOKEN_KEY = 'ydt_refresh_token'

function readStoredToken() {
  const stored = localStorage.getItem(ACCESS_TOKEN_KEY) || ''
  if (stored && isJwtExpired(stored)) {
    localStorage.removeItem(ACCESS_TOKEN_KEY)
    return ''
  }
  return stored
}

function readStoredRefreshToken() {
  return localStorage.getItem(REFRESH_TOKEN_KEY) || ''
}

export const useUserStore = defineStore('user', () => {
  const token = ref(readStoredToken())
  const refreshToken = ref(readStoredRefreshToken())
  const user = ref(null)

  const roleCode = computed(() => user.value?.roleCode || '')
  const isAdmin = computed(() => roleCode.value === 'ADMIN')
  const isSchool = computed(() => roleCode.value === 'SCHOOL')
  const isCoach = computed(() => roleCode.value === 'COACH')
  const isStudent = computed(() => roleCode.value === 'STUDENT')

  function setAuth(t, u, rt) {
    const prevId = user.value?.id ?? user.value?.userId ?? ''
    const nextId = u?.id ?? u?.userId ?? ''
    if (prevId && nextId && String(prevId) !== String(nextId)) {
      resetGlobalAgentRunTracker()
    }
    token.value = t || ''
    if (u !== undefined) {
      user.value = u
    }
    if (token.value) {
      localStorage.setItem(ACCESS_TOKEN_KEY, token.value)
    } else {
      localStorage.removeItem(ACCESS_TOKEN_KEY)
    }
    if (rt !== undefined) {
      refreshToken.value = rt || ''
      if (refreshToken.value) {
        localStorage.setItem(REFRESH_TOKEN_KEY, refreshToken.value)
      } else {
        localStorage.removeItem(REFRESH_TOKEN_KEY)
      }
    }
  }

  function setUser(u) {
    user.value = u
  }

  function clearAuth() {
    token.value = ''
    refreshToken.value = ''
    user.value = null
    localStorage.removeItem(ACCESS_TOKEN_KEY)
    localStorage.removeItem(REFRESH_TOKEN_KEY)
    resetOfficialInfoCache()
    resetGlobalAgentRunTracker()
    resetAlertCenterState()
  }

  async function logout() {
    const currentToken = token.value
    const currentRefreshToken = refreshToken.value
    try {
      if ((currentToken || currentRefreshToken) && typeof authApi.logoutApi === 'function') {
        await authApi.logoutApi(currentRefreshToken || undefined)
      }
    } catch {
      // 网络或令牌异常静默容错，确保本地双令牌必定清理
    } finally {
      clearAuth()
    }
  }

  async function loadProfile(config) {
    if (!token.value) return
    if (isJwtExpired(token.value)) {
      clearAuth()
      throw new Error('登录已过期，请重新登录')
    }
    user.value = config !== undefined ? await authApi.fetchMe(config) : await authApi.fetchMe()
  }

  return {
    token,
    refreshToken,
    user,
    roleCode,
    isAdmin,
    isSchool,
    isCoach,
    isStudent,
    setAuth,
    setUser,
    clearAuth,
    logout,
    loadProfile,
  }
})
