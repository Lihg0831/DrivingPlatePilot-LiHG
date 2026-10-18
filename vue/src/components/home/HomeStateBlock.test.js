import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import HomeStateBlock from './HomeStateBlock.vue'

describe('HomeStateBlock', () => {
  it('renders the default slot when items are available', () => {
    const wrapper = mount(HomeStateBlock, {
      props: { items: [{ id: 1 }] },
      slots: { default: '<p data-testid="content">榜单内容</p>' },
    })

    expect(wrapper.get('[data-testid="content"]').text()).toBe('榜单内容')
    expect(wrapper.text()).not.toContain('暂无数据')
  })

  it('renders the loading state before data is available', () => {
    const wrapper = mount(HomeStateBlock, { props: { loading: true } })

    expect(wrapper.text()).toContain('正在加载...')
    expect(wrapper.text()).not.toContain('暂无数据')
  })

  it('renders the error state and emits retry', async () => {
    const wrapper = mount(HomeStateBlock, { props: { error: '评价服务离线' } })

    expect(wrapper.text()).toContain('加载失败：评价服务离线')
    await wrapper.get('button.text-button').trigger('click')

    expect(wrapper.emitted('retry')).toHaveLength(1)
  })

  it('renders the empty state when the request succeeds without items', () => {
    const wrapper = mount(HomeStateBlock, { props: { items: [] } })

    expect(wrapper.text()).toContain('暂无数据')
  })
})
