import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createGuestActions, GUEST_ACTIONS_KEY } from './questionActions'

beforeEach(() => localStorage.clear())
afterEach(() => vi.restoreAllMocks())

describe('guest question actions', () => {
  it('reads and writes versioned guest actions', () => {
    const actions = createGuestActions()

    expect(GUEST_ACTIONS_KEY).toBe('ydt_question_actions_v1')
    expect(actions.get(12)).toEqual({ favorite: false, marked: false })
    expect(actions.set(12, { favorite: true, marked: false })).toEqual({ favorite: true, marked: false })
    expect(createGuestActions().get(12)).toEqual({ favorite: true, marked: false })
  })

  it('ignores invalid entries and clears corrupted JSON', () => {
    localStorage.setItem(GUEST_ACTIONS_KEY, '{broken')
    expect(createGuestActions().snapshot()).toEqual({})
    expect(localStorage.getItem(GUEST_ACTIONS_KEY)).toBeNull()

    localStorage.setItem(GUEST_ACTIONS_KEY, JSON.stringify({
      1: { favorite: true, marked: 'yes' },
      2: null,
      3: { favorite: false, marked: true },
    }))
    expect(createGuestActions().snapshot()).toEqual({
      1: { favorite: true, marked: false },
      3: { favorite: false, marked: true },
    })
  })

  it('toggles independent fields, removes empty entries, and snapshots deeply', () => {
    const actions = createGuestActions()
    actions.toggle(9, 'favorite')
    actions.toggle(9, 'marked')
    expect(actions.get(9)).toEqual({ favorite: true, marked: true })

    const copy = actions.snapshot()
    copy[9].favorite = false
    expect(actions.get(9).favorite).toBe(true)

    actions.set(9, { favorite: false, marked: false })
    expect(actions.snapshot()).toEqual({})
    expect(() => actions.toggle(9, 'unknown')).toThrow()
  })

  it('keeps action changes usable when browser storage throws', () => {
    const storage = {
      getItem: vi.fn(() => null),
      setItem: vi.fn(() => { throw new Error('quota') }),
      removeItem: vi.fn(),
    }
    const actions = createGuestActions(storage)

    expect(() => actions.set(12, { favorite: true, marked: true })).not.toThrow()
    expect(actions.get(12)).toEqual({ favorite: true, marked: true })
  })

  it('keeps action changes usable when the localStorage getter throws', () => {
    const descriptor = Object.getOwnPropertyDescriptor(window, 'localStorage')
    Object.defineProperty(window, 'localStorage', {
      configurable: true,
      get() { throw new Error('storage getter failure') },
    })

    try {
      const actions = createGuestActions()
      expect(() => actions.set(12, { favorite: true })).not.toThrow()
      expect(actions.get(12)).toEqual({ favorite: true, marked: false })
    } finally {
      Object.defineProperty(window, 'localStorage', descriptor)
    }
  })

  it('keeps in-memory actions when a later storage read throws', () => {
    let reads = 0
    const storage = {
      getItem: vi.fn(() => {
        reads += 1
        if (reads > 1) throw new Error('storage read failure')
        return null
      }),
      setItem: vi.fn(),
      removeItem: vi.fn(),
    }
    const actions = createGuestActions(storage)

    actions.set(1, { favorite: true })
    actions.set(2, { marked: true })

    expect(actions.snapshot()).toEqual({
      1: { favorite: true, marked: false },
      2: { favorite: false, marked: true },
    })
  })

  it('merges mutations from multiple action instances before each write', () => {
    const first = createGuestActions()
    const second = createGuestActions()

    first.set(1, { favorite: true })
    second.set(2, { marked: true })

    expect(createGuestActions().snapshot()).toEqual({
      1: { favorite: true, marked: false },
      2: { favorite: false, marked: true },
    })
  })

  it('preserves independent fields when multiple instances toggle the same question', () => {
    const first = createGuestActions()
    const second = createGuestActions()

    expect(first.toggle(1, 'favorite')).toEqual({ favorite: true, marked: false })
    expect(second.toggle(1, 'marked')).toEqual({ favorite: true, marked: true })

    expect(createGuestActions().get(1)).toEqual({ favorite: true, marked: true })
  })
})
