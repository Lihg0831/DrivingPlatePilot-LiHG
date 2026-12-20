import { readFileSync, existsSync } from 'node:fs'
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import BrandMark from './BrandMark.vue'

describe('BrandMark & 驾考直通车 brand identity (AC-UI-01)', () => {
  it('renders the custom Express Lane Shield SVG with viewBox 0 0 40 40 and brand aria-label', () => {
    const wrapper = mount(BrandMark, { props: { size: 34 } })
    const svg = wrapper.get('svg')

    expect(svg.attributes('viewBox')).toBe('0 0 40 40')
    expect(svg.attributes('aria-label')).toBe('驾考直通车')
    expect(svg.attributes('width')).toBe('34')
    expect(svg.attributes('height')).toBe('34')
    expect(svg.find('linearGradient').exists()).toBe(true)
    expect(svg.html()).toContain('#F5B027')
  })

  it('generates distinct SVG gradient IDs across multiple mounted instances on the same page', () => {
    const first = mount(BrandMark)
    const second = mount(BrandMark)

    const firstId = first.get('linearGradient').attributes('id')
    const secondId = second.get('linearGradient').attributes('id')

    expect(firstId).toBeTruthy()
    expect(secondId).toBeTruthy()
    expect(firstId).not.toBe(secondId)
    expect(first.html()).toContain(`url(#${firstId})`)
    expect(second.html()).toContain(`url(#${secondId})`)
  })

  it('supports monochrome variant using currentColor for dark HUD overlays', () => {
    const wrapper = mount(BrandMark, { props: { size: 26, variant: 'mono' } })
    const svg = wrapper.get('svg')

    expect(svg.attributes('viewBox')).toBe('0 0 40 40')
    expect(svg.attributes('aria-label')).toBe('驾考直通车')
    expect(svg.find('linearGradient').exists()).toBe(false)
    expect(svg.html()).toContain('currentColor')
    expect(svg.html()).toContain('M14.3 15.2L20 9.4L25.7 15.2')
  })

  it('replaces legacy brand name and AI pill across portal, workspace, login, overlay, and favicon', () => {
    const indexHtml = readFileSync('index.html', 'utf8')
    const homePage = readFileSync('src/views/HomePage.vue', 'utf8')
    const mainLayout = readFileSync('src/layout/MainLayout.vue', 'utf8')
    const loginView = readFileSync('src/views/Login.vue', 'utf8')
    const portalOverlay = readFileSync('src/components/portal/WorkspacePortalOverlay.vue', 'utf8')

    expect(existsSync('public/favicon.svg')).toBe(true)
    const faviconSvg = readFileSync('public/favicon.svg', 'utf8')
    expect(faviconSvg).toContain('viewBox="0 0 40 40"')
    expect(faviconSvg).toContain('#F5B027')

    expect(indexHtml).toContain('<title>驾考直通车</title>')
    expect(indexHtml).toContain('href="/favicon.svg"')
    expect(indexHtml).not.toContain('驾考一点通')

    expect(homePage).toContain('驾考直通车')
    expect(homePage).not.toContain('驾考一点通')
    expect(homePage).not.toContain('AI 驾培')

    expect(mainLayout).toContain('驾考直通车')
    expect(mainLayout).not.toContain('驾考一点通')

    expect(loginView).toContain('驾考直通车')
    expect(loginView).toContain('BrandMark')
    expect(loginView).not.toContain('驾考一点通')

    expect(portalOverlay).toContain('variant="mono"')
  })
})
