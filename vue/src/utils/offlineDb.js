const DB_NAME = 'ydt_offline_study_db'
const DB_VERSION = 1
const STORE_PACKS = 'offline_packs'
const STORE_WRONG = 'pending_wrong_items'
const STORE_PROGRESS = 'local_progress'

const memoryPacks = new Map()
const memoryWrongItems = new Map()
const memoryProgress = new Map()

let dbPromise = null

export function resolveOfflineIdentityKey(user) {
  const id = user?.id ?? user?.userId
  if (id === undefined || id === null || id === '') {
    return 'GUEST'
  }
  const role = String(user?.roleCode || 'STUDENT').trim().toUpperCase() || 'STUDENT'
  return `${role}:${String(id)}`
}

export function normalizeIdentityKey(identityKey) {
  const raw = String(identityKey || '').trim()
  return raw || 'GUEST'
}

export function buildOfflinePackKey({ subject = 1, licenseType = 'C1', regionCode = 'ALL' } = {}) {
  const s = Number(subject) === 4 ? 4 : 1
  const lic = String(licenseType || 'C1').trim().toUpperCase() || 'C1'
  const reg = String(regionCode || 'ALL').trim().toUpperCase() || 'ALL'
  return `S${s}:${lic}:${reg}`
}

function hasIndexedDb() {
  return typeof indexedDB !== 'undefined' && typeof indexedDB?.open === 'function'
}

function openDb() {
  if (!hasIndexedDb()) {
    return Promise.resolve(null)
  }
  if (dbPromise) {
    return dbPromise
  }
  dbPromise = new Promise((resolve) => {
    try {
      const req = indexedDB.open(DB_NAME, DB_VERSION)
      req.onupgradeneeded = (event) => {
        const db = event.target?.result
        if (!db) return
        if (!db.objectStoreNames.contains(STORE_PACKS)) {
          db.createObjectStore(STORE_PACKS, { keyPath: 'packKey' })
        }
        if (!db.objectStoreNames.contains(STORE_WRONG)) {
          const store = db.createObjectStore(STORE_WRONG, { keyPath: 'recordKey' })
          store.createIndex('by_identity', 'identityKey', { unique: false })
        }
        if (!db.objectStoreNames.contains(STORE_PROGRESS)) {
          const store = db.createObjectStore(STORE_PROGRESS, { keyPath: 'progressKey' })
          store.createIndex('by_identity', 'identityKey', { unique: false })
        }
      }
      req.onsuccess = () => resolve(req.result)
      req.onerror = () => resolve(null)
      req.onblocked = () => resolve(null)
    } catch {
      resolve(null)
    }
  })
  return dbPromise
}

function idbReq(request) {
  return new Promise((resolve, reject) => {
    request.onsuccess = () => resolve(request.result)
    request.onerror = () => reject(request.error)
  })
}

function clonePlain(obj) {
  return JSON.parse(JSON.stringify(obj))
}

export async function saveOfflinePack(pack) {
  if (!pack || typeof pack !== 'object') {
    throw new Error('无效的离线题库包')
  }
  const packKey = String(
    pack.packKey || buildOfflinePackKey({
      subject: pack.subject,
      licenseType: pack.licenseType,
      regionCode: pack.regionCode,
    }),
  ).trim()
  const record = clonePlain({
    ...pack,
    packKey,
    total: Number(pack.total ?? (Array.isArray(pack.questions) ? pack.questions.length : 0)),
    questions: Array.isArray(pack.questions) ? pack.questions : [],
    cachedAt: pack.cachedAt || new Date().toISOString(),
  })
  memoryPacks.set(packKey, record)

  const db = await openDb()
  if (!db) return record
  try {
    const tx = db.transaction(STORE_PACKS, 'readwrite')
    await idbReq(tx.objectStore(STORE_PACKS).put(record))
  } catch {
    // Fallback already stored in memoryPacks
  }
  return record
}

export async function getOfflinePack(packKey) {
  const key = String(packKey || '').trim()
  if (!key) return null
  const db = await openDb()
  if (db) {
    try {
      const tx = db.transaction(STORE_PACKS, 'readonly')
      const res = await idbReq(tx.objectStore(STORE_PACKS).get(key))
      if (res) {
        memoryPacks.set(key, res)
        return clonePlain(res)
      }
    } catch {
      // fall through to memory
    }
  }
  const mem = memoryPacks.get(key)
  return mem ? clonePlain(mem) : null
}

export async function listOfflinePacks() {
  const db = await openDb()
  let rows = null
  if (db) {
    try {
      const tx = db.transaction(STORE_PACKS, 'readonly')
      rows = await idbReq(tx.objectStore(STORE_PACKS).getAll())
    } catch {
      rows = null
    }
  }
  const list = Array.isArray(rows) ? rows.map(clonePlain) : Array.from(memoryPacks.values()).map(clonePlain)
  return list.sort((a, b) => String(b.cachedAt || '').localeCompare(String(a.cachedAt || '')))
}

export async function deleteOfflinePack(packKey) {
  const key = String(packKey || '').trim()
  if (!key) return
  memoryPacks.delete(key)
  const db = await openDb()
  if (!db) return
  try {
    const tx = db.transaction(STORE_PACKS, 'readwrite')
    await idbReq(tx.objectStore(STORE_PACKS).delete(key))
  } catch {
    // memory already deleted
  }
}

export async function enqueueWrongItem(identityKey, item) {
  const idKey = normalizeIdentityKey(identityKey)
  const questionId = Number(item?.questionId)
  if (!Number.isFinite(questionId) || questionId <= 0) {
    throw new Error('无效的错题 ID')
  }
  const recordKey = `${idKey}::${questionId}`
  const record = clonePlain({
    recordKey,
    identityKey: idKey,
    questionId,
    userAnswer: String(item?.userAnswer || '').trim(),
    subject: item?.subject != null ? Number(item.subject) : null,
    title: item?.title ? String(item.title) : '',
    enqueuedAt: item?.enqueuedAt || new Date().toISOString(),
  })
  memoryWrongItems.set(recordKey, record)

  const db = await openDb()
  if (!db) return record
  try {
    const tx = db.transaction(STORE_WRONG, 'readwrite')
    await idbReq(tx.objectStore(STORE_WRONG).put(record))
  } catch {
    // fallback in memory
  }
  return record
}

export async function listPendingWrongItems(identityKey) {
  const idKey = normalizeIdentityKey(identityKey)
  const db = await openDb()
  if (db) {
    try {
      const tx = db.transaction(STORE_WRONG, 'readonly')
      const store = tx.objectStore(STORE_WRONG)
      const index = store.index('by_identity')
      const rows = await idbReq(index.getAll(idKey))
      if (Array.isArray(rows)) {
        return rows
          .filter((row) => row?.identityKey === idKey)
          .map(clonePlain)
          .sort((a, b) => String(a.enqueuedAt || '').localeCompare(String(b.enqueuedAt || '')))
      }
    } catch {
      // fall through to memory
    }
  }
  return Array.from(memoryWrongItems.values())
    .filter((row) => row.identityKey === idKey)
    .map(clonePlain)
    .sort((a, b) => String(a.enqueuedAt || '').localeCompare(String(b.enqueuedAt || '')))
}

export async function clearPendingWrongItems(identityKey, questionIds = null) {
  const idKey = normalizeIdentityKey(identityKey)
  const targetSet = Array.isArray(questionIds)
    ? new Set(questionIds.map((q) => Number(q)).filter((q) => Number.isFinite(q)))
    : null

  for (const [k, v] of memoryWrongItems.entries()) {
    if (v.identityKey === idKey && (!targetSet || targetSet.has(Number(v.questionId)))) {
      memoryWrongItems.delete(k)
    }
  }

  const db = await openDb()
  if (!db) return
  try {
    const items = await listPendingWrongItems(idKey)
    const keysToDelete = items
      .filter((item) => !targetSet || targetSet.has(Number(item.questionId)))
      .map((item) => item.recordKey)
    if (!keysToDelete.length) return
    const tx = db.transaction(STORE_WRONG, 'readwrite')
    const store = tx.objectStore(STORE_WRONG)
    await Promise.all(keysToDelete.map((key) => idbReq(store.delete(key))))
  } catch {
    // memory already cleared
  }
}

export async function saveLocalProgress(identityKey, scopeKey, progress) {
  const idKey = normalizeIdentityKey(identityKey)
  const scope = String(scopeKey || 'DEFAULT').trim() || 'DEFAULT'
  const progressKey = `${idKey}::${scope}`
  const record = clonePlain({
    progressKey,
    identityKey: idKey,
    scopeKey: scope,
    ...(progress || {}),
    updatedAt: new Date().toISOString(),
  })
  memoryProgress.set(progressKey, record)

  const db = await openDb()
  if (!db) return record
  try {
    const tx = db.transaction(STORE_PROGRESS, 'readwrite')
    await idbReq(tx.objectStore(STORE_PROGRESS).put(record))
  } catch {
    // memory fallback
  }
  return record
}

export async function getLocalProgress(identityKey, scopeKey) {
  const idKey = normalizeIdentityKey(identityKey)
  const scope = String(scopeKey || 'DEFAULT').trim() || 'DEFAULT'
  const progressKey = `${idKey}::${scope}`
  const db = await openDb()
  if (db) {
    try {
      const tx = db.transaction(STORE_PROGRESS, 'readonly')
      const res = await idbReq(tx.objectStore(STORE_PROGRESS).get(progressKey))
      if (res && res.identityKey === idKey) {
        memoryProgress.set(progressKey, res)
        return clonePlain(res)
      }
    } catch {
      // memory fallback
    }
  }
  const mem = memoryProgress.get(progressKey)
  return mem && mem.identityKey === idKey ? clonePlain(mem) : null
}

export async function clearLocalProgress(identityKey, scopeKey = null) {
  const idKey = normalizeIdentityKey(identityKey)
  const scope = scopeKey ? String(scopeKey).trim() : null
  const keysToDelete = []
  for (const [k, v] of memoryProgress.entries()) {
    if (v.identityKey === idKey && (!scope || v.scopeKey === scope)) {
      memoryProgress.delete(k)
      keysToDelete.push(k)
    }
  }
  const db = await openDb()
  if (!db) return
  try {
    const tx = db.transaction(STORE_PROGRESS, 'readwrite')
    const store = tx.objectStore(STORE_PROGRESS)
    if (scope) {
      await idbReq(store.delete(`${idKey}::${scope}`))
    } else {
      const index = store.index('by_identity')
      const rows = await idbReq(index.getAll(idKey))
      if (Array.isArray(rows) && rows.length) {
        await Promise.all(rows.map((r) => idbReq(store.delete(r.progressKey))))
      } else if (keysToDelete.length) {
        await Promise.all(keysToDelete.map((k) => idbReq(store.delete(k))))
      }
    }
  } catch {
    // ignore
  }
}

export function resetOfflineMemoryFallback() {
  memoryPacks.clear()
  memoryWrongItems.clear()
  memoryProgress.clear()
  dbPromise = null
}
