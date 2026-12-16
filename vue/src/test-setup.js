import { config } from '@vue/test-utils'
import * as ElementPlusNamespace from 'element-plus'

const ElementPlusPlugin =
  ElementPlusNamespace.default || ElementPlusNamespace.ElementPlus || ElementPlusNamespace

if (ElementPlusPlugin && typeof ElementPlusPlugin.install === 'function') {
  config.global.plugins = [...(config.global.plugins || []), ElementPlusPlugin]
}

if (typeof globalThis.ResizeObserver === 'undefined') {
  globalThis.ResizeObserver = class ResizeObserver {
    observe() {}
    unobserve() {}
    disconnect() {}
  }
}
