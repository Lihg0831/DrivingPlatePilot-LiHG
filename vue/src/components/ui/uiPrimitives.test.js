import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { KeepAlive, defineComponent, h, nextTick, ref } from 'vue'
import { Button, buttonVariants } from './button'
import {
  Card,
  CardAction,
  CardContent,
  CardDescription,
  CardFooter,
  CardHeader,
  CardTitle,
} from './card'
import { Badge, badgeVariants } from './badge'
import {
  Table,
  TableBody,
  TableCaption,
  TableCell,
  TableFooter,
  TableHead,
  TableHeader,
  TableRow,
} from './table'
import { Input } from './input'
import { Textarea } from './textarea'
import { Label } from './label'
import {
  Select,
  SelectContent,
  SelectGroup,
  SelectItem,
  SelectLabel,
  SelectSeparator,
  SelectTrigger,
  SelectValue,
} from './select'
import {
  Dialog,
  DialogClose,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from './dialog'
import {
  Sheet,
  SheetClose,
  SheetContent,
  SheetDescription,
  SheetFooter,
  SheetHeader,
  SheetTitle,
  SheetTrigger,
} from './sheet'
import { Tabs, TabsContent, TabsList, TabsTrigger } from './tabs'
import { Separator } from './separator'
import { Skeleton } from './skeleton'
import { Avatar, AvatarFallback, AvatarImage } from './avatar'
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from './tooltip'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuGroup,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from './dropdown-menu'
import { Alert, AlertDescription, AlertTitle, alertVariants } from './alert'
import { Switch } from './switch'
import { Progress } from './progress'

enableAutoUnmount(afterEach)

describe('shadcn-vue UI primitives', () => {
  afterEach(() => {
    document.body.innerHTML = ''
  })

  it('exports all 19 primitive modules and variant helpers', () => {
    expect(typeof buttonVariants).toBe('function')
    expect(typeof badgeVariants).toBe('function')
    expect(typeof alertVariants).toBe('function')
    expect(Button).toBeTruthy()
    expect(Card).toBeTruthy()
    expect(CardAction).toBeTruthy()
    expect(Badge).toBeTruthy()
    expect(Table).toBeTruthy()
    expect(Input).toBeTruthy()
    expect(Textarea).toBeTruthy()
    expect(Label).toBeTruthy()
    expect(Select).toBeTruthy()
    expect(Dialog).toBeTruthy()
    expect(Sheet).toBeTruthy()
    expect(Tabs).toBeTruthy()
    expect(Separator).toBeTruthy()
    expect(Skeleton).toBeTruthy()
    expect(Avatar).toBeTruthy()
    expect(TooltipProvider).toBeTruthy()
    expect(DropdownMenu).toBeTruthy()
    expect(DropdownMenuGroup).toBeTruthy()
    expect(Alert).toBeTruthy()
    expect(Switch).toBeTruthy()
    expect(Progress).toBeTruthy()
  })

  it('renders Button, Card, Badge, Table, Alert, Separator, Skeleton, Avatar, and Progress cleanly', () => {
    const wrapper = mount({
      components: {
        Button,
        Card,
        CardHeader,
        CardTitle,
        CardDescription,
        CardAction,
        CardContent,
        CardFooter,
        Badge,
        Table,
        TableHeader,
        TableBody,
        TableFooter,
        TableHead,
        TableRow,
        TableCell,
        TableCaption,
        Alert,
        AlertTitle,
        AlertDescription,
        Separator,
        Skeleton,
        Avatar,
        AvatarImage,
        AvatarFallback,
        Progress,
      },
      template: `
        <div class="ws-root">
          <Card>
            <CardHeader>
              <CardTitle>工作台概览</CardTitle>
              <CardDescription>最新运行状态</CardDescription>
              <CardAction><Badge variant="secondary">正常</Badge></CardAction>
            </CardHeader>
            <CardContent>
              <Alert variant="destructive">
                <AlertTitle>提示</AlertTitle>
                <AlertDescription>请检查配置</AlertDescription>
              </Alert>
              <Separator class="my-2" />
              <Skeleton class="h-4 w-24" />
              <Progress :model-value="65" />
              <Avatar>
                <AvatarImage src="https://example.com/a.png" />
                <AvatarFallback>驾</AvatarFallback>
              </Avatar>
              <Table>
                <TableCaption>统计</TableCaption>
                <TableHeader><TableRow><TableHead>名称</TableHead></TableRow></TableHeader>
                <TableBody><TableRow><TableCell>科目一</TableCell></TableRow></TableBody>
                <TableFooter><TableRow><TableCell>合计</TableCell></TableRow></TableFooter>
              </Table>
            </CardContent>
            <CardFooter>
              <Button variant="outline" size="sm">刷新</Button>
            </CardFooter>
          </Card>
        </div>
      `,
    })

    expect(wrapper.text()).toContain('工作台概览')
    expect(wrapper.text()).toContain('最新运行状态')
    expect(wrapper.text()).toContain('正常')
    expect(wrapper.text()).toContain('请检查配置')
    expect(wrapper.text()).toContain('科目一')
    expect(wrapper.text()).toContain('刷新')
    expect(wrapper.get('[data-slot="progress-indicator"]').attributes('style')).toContain('translateX(-35%)')
  })

  it('supports v-model on Input, Textarea, Switch, and Tabs', async () => {
    const wrapper = mount({
      components: { Input, Textarea, Label, Switch, Tabs, TabsList, TabsTrigger, TabsContent },
      setup() {
        const text = ref('初始')
        const note = ref('备注')
        const enabled = ref(false)
        const tab = ref('a')
        return { text, note, enabled, tab }
      },
      template: `
        <div>
          <Label for="name-input">名称</Label>
          <Input id="name-input" v-model="text" />
          <Textarea v-model="note" />
          <Switch v-model="enabled" aria-label="开关" />
          <Tabs v-model="tab">
            <TabsList>
              <TabsTrigger value="a">页签A</TabsTrigger>
              <TabsTrigger value="b">页签B</TabsTrigger>
            </TabsList>
            <TabsContent value="a">内容A</TabsContent>
            <TabsContent value="b">内容B</TabsContent>
          </Tabs>
        </div>
      `,
    })

    const input = wrapper.get('input')
    await input.setValue('更新')
    expect(wrapper.vm.text).toBe('更新')

    const textarea = wrapper.get('textarea')
    await textarea.setValue('新备注')
    expect(wrapper.vm.note).toBe('新备注')

    await wrapper.get('[data-slot="switch"]').trigger('click')
    expect(wrapper.vm.enabled).toBe(true)

    expect(wrapper.text()).toContain('内容A')
    const tabB = wrapper.findAll('[data-slot="tabs-trigger"]')[1]
    await tabB.trigger('mousedown', { button: 0 })
    await nextTick()
    expect(wrapper.vm.tab).toBe('b')
    expect(wrapper.text()).toContain('内容B')
  })

  it('accepts null modelValue on Select, Switch, and Progress without Vue prop warnings', () => {
    const warnSpy = vi.spyOn(console, 'warn').mockImplementation(() => {})
    try {
      const wrapper = mount({
        components: { Select, SelectTrigger, SelectValue, Switch, Progress },
        template: `
          <div>
            <Select :model-value="null">
              <SelectTrigger><SelectValue placeholder="请选择" /></SelectTrigger>
            </Select>
            <Switch :model-value="null" aria-label="可空开关" />
            <Progress :model-value="null" />
          </div>
        `,
      })

      expect(wrapper.get('[data-slot="progress-indicator"]').attributes('style')).toContain('translateX(-100%)')
      expect(warnSpy).not.toHaveBeenCalled()
    } finally {
      warnSpy.mockRestore()
    }
  })

  it('marks teleported Dialog and Sheet portal nodes with data-ws-portal', async () => {
    const wrapper = mount(
      {
        components: {
          Dialog,
          DialogTrigger,
          DialogContent,
          DialogHeader,
          DialogTitle,
          DialogDescription,
          DialogFooter,
          DialogClose,
          Sheet,
          SheetTrigger,
          SheetContent,
          SheetHeader,
          SheetTitle,
          SheetDescription,
          SheetFooter,
          SheetClose,
          Select,
          SelectTrigger,
          SelectValue,
          SelectContent,
          SelectGroup,
          SelectLabel,
          SelectItem,
          SelectSeparator,
          TooltipProvider,
          Tooltip,
          TooltipTrigger,
          TooltipContent,
          DropdownMenu,
          DropdownMenuTrigger,
          DropdownMenuContent,
          DropdownMenuLabel,
          DropdownMenuSeparator,
          DropdownMenuItem,
        },
        template: `
          <div>
            <Dialog :open="true">
              <DialogTrigger>打开</DialogTrigger>
              <DialogContent>
                <DialogHeader>
                  <DialogTitle>弹窗标题</DialogTitle>
                  <DialogDescription>弹窗描述</DialogDescription>
                </DialogHeader>
                <DialogFooter><DialogClose>关闭</DialogClose></DialogFooter>
              </DialogContent>
            </Dialog>
            <Sheet :open="true">
              <SheetTrigger>抽屉</SheetTrigger>
              <SheetContent side="right">
                <SheetHeader>
                  <SheetTitle>抽屉标题</SheetTitle>
                  <SheetDescription>抽屉描述</SheetDescription>
                </SheetHeader>
                <SheetFooter><SheetClose>完成</SheetClose></SheetFooter>
              </SheetContent>
            </Sheet>
            <Select :open="true">
              <SelectTrigger><SelectValue placeholder="请选择" /></SelectTrigger>
              <SelectContent>
                <SelectGroup>
                  <SelectLabel as="span">分组</SelectLabel>
                  <SelectItem value="one">选项一</SelectItem>
                  <SelectSeparator />
                </SelectGroup>
              </SelectContent>
            </Select>
            <TooltipProvider>
              <Tooltip :open="true">
                <TooltipTrigger>悬浮</TooltipTrigger>
                <TooltipContent>提示气泡</TooltipContent>
              </Tooltip>
            </TooltipProvider>
            <DropdownMenu :open="true">
              <DropdownMenuTrigger>菜单</DropdownMenuTrigger>
              <DropdownMenuContent>
                <DropdownMenuLabel>操作</DropdownMenuLabel>
                <DropdownMenuSeparator />
                <DropdownMenuItem>编辑</DropdownMenuItem>
              </DropdownMenuContent>
            </DropdownMenu>
          </div>
        `,
      },
      { attachTo: document.body },
    )

    await flushPromises()
    await nextTick()
    await flushPromises()

    const portalNodes = document.body.querySelectorAll('[data-ws-portal]')
    expect(portalNodes.length).toBeGreaterThanOrEqual(4)
    expect(document.body.textContent).toContain('弹窗标题')
    expect(document.body.textContent).toContain('抽屉标题')
    expect(document.body.textContent).toContain('选项一')
    expect(document.body.textContent).toContain('操作')
    expect(document.body.querySelector('[data-slot="select-label"]')?.tagName).toBe('SPAN')

    wrapper.unmount()
    await flushPromises()
  })

  it('closes controlled Dialog and Sheet on KeepAlive deactivation and releases body scroll lock and aria-hidden', async () => {
    const bg = document.createElement('div')
    bg.id = 'app-bg-controlled'
    bg.textContent = 'background'
    document.body.appendChild(bg)

    const dialogOpen = ref(false)
    const sheetOpen = ref(false)
    const activeView = ref('main')

    const MainView = defineComponent({
      name: 'MainOverlayView',
      components: {
        Dialog,
        DialogContent,
        DialogHeader,
        DialogTitle,
        DialogDescription,
        Sheet,
        SheetContent,
        SheetHeader,
        SheetTitle,
        SheetDescription,
      },
      setup() {
        return { dialogOpen, sheetOpen }
      },
      template: `
        <div>
          <Dialog v-model:open="dialogOpen">
            <DialogContent>
              <DialogHeader>
                <DialogTitle>保活弹窗</DialogTitle>
                <DialogDescription>弹窗内容</DialogDescription>
              </DialogHeader>
            </DialogContent>
          </Dialog>
          <Sheet v-model:open="sheetOpen">
            <SheetContent side="right">
              <SheetHeader>
                <SheetTitle>保活抽屉</SheetTitle>
                <SheetDescription>抽屉内容</SheetDescription>
              </SheetHeader>
            </SheetContent>
          </Sheet>
        </div>
      `,
    })

    const OtherView = defineComponent({
      name: 'OtherKeepAliveView',
      render: () => h('div', { 'data-testid': 'other-view' }, 'other'),
    })

    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () => (activeView.value === 'main' ? h(MainView, { key: 'main' }) : h(OtherView, { key: 'other' })),
          })
      },
    })

    const hostWrapper = mount(Host, { attachTo: document.body })
    try {
      dialogOpen.value = true
      await flushPromises()
      await nextTick()
      await flushPromises()
      await nextTick()

      expect(document.body.querySelector('[data-slot="dialog-content"]')).toBeTruthy()
      expect(bg.getAttribute('aria-hidden')).toBe('true')
      expect(document.body.style.overflow).toBe('hidden')
      expect(document.body.style.pointerEvents).toBe('none')

      activeView.value = 'other'
      await flushPromises()
      await nextTick()
      await flushPromises()
      await nextTick()

      expect(dialogOpen.value).toBe(false)
      expect(document.body.querySelector('[data-slot="dialog-content"]')).toBeNull()
      expect(bg.getAttribute('aria-hidden')).toBeNull()
      expect(document.body.style.overflow).toBe('')
      expect(document.body.style.pointerEvents).toBe('')

      // Reactivate and verify Dialog stays closed, then test Sheet
      activeView.value = 'main'
      await flushPromises()
      await nextTick()
      expect(document.body.querySelector('[data-slot="dialog-content"]')).toBeNull()

      sheetOpen.value = true
      await flushPromises()
      await nextTick()
      await flushPromises()
      await nextTick()

      expect(document.body.querySelector('[data-slot="sheet-content"]')).toBeTruthy()
      expect(bg.getAttribute('aria-hidden')).toBe('true')
      expect(document.body.style.overflow).toBe('hidden')

      activeView.value = 'other'
      await flushPromises()
      await nextTick()
      await flushPromises()
      await nextTick()

      expect(sheetOpen.value).toBe(false)
      expect(document.body.querySelector('[data-slot="sheet-content"]')).toBeNull()
      expect(bg.getAttribute('aria-hidden')).toBeNull()
      expect(document.body.style.overflow).toBe('')
      expect(document.body.style.pointerEvents).toBe('')
    } finally {
      hostWrapper.unmount()
      document.body.removeAttribute('style')
    }
  })

  it('closes uncontrolled DropdownMenu and Select on KeepAlive deactivation and stays closed on reactivation', async () => {
    const bg = document.createElement('div')
    bg.id = 'app-bg-uncontrolled'
    bg.textContent = 'background'
    document.body.appendChild(bg)

    const activeView = ref('menu')

    const MenuView = defineComponent({
      name: 'UncontrolledMenuView',
      components: {
        DropdownMenu,
        DropdownMenuTrigger,
        DropdownMenuContent,
        DropdownMenuItem,
      },
      template: `
        <div>
          <DropdownMenu :default-open="true">
            <DropdownMenuTrigger>更多操作</DropdownMenuTrigger>
            <DropdownMenuContent>
              <DropdownMenuItem>导出明细</DropdownMenuItem>
            </DropdownMenuContent>
          </DropdownMenu>
        </div>
      `,
    })

    const SelectView = defineComponent({
      name: 'UncontrolledSelectView',
      components: {
        Select,
        SelectTrigger,
        SelectValue,
        SelectContent,
        SelectItem,
      },
      template: `
        <div>
          <Select :default-open="true">
            <SelectTrigger><SelectValue placeholder="请选择" /></SelectTrigger>
            <SelectContent>
              <SelectItem value="a">选项A</SelectItem>
            </SelectContent>
          </Select>
        </div>
      `,
    })

    const OtherView = defineComponent({
      name: 'OtherView2',
      render: () => h('div', 'other'),
    })

    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () => {
              if (activeView.value === 'menu') return h(MenuView, { key: 'menu' })
              if (activeView.value === 'select') return h(SelectView, { key: 'select' })
              return h(OtherView, { key: 'other' })
            },
          })
      },
    })

    const hostWrapper = mount(Host, { attachTo: document.body })
    try {
      await flushPromises()
      await nextTick()
      await flushPromises()
      await nextTick()

      expect(document.body.querySelector('[data-slot="dropdown-menu-content"]')).toBeTruthy()
      expect(document.body.style.overflow).toBe('hidden')
      expect(document.body.style.pointerEvents).toBe('none')

      // Deactivate MenuView
      activeView.value = 'other'
      await flushPromises()
      await nextTick()
      await flushPromises()
      await nextTick()

      expect(document.body.querySelector('[data-slot="dropdown-menu-content"]')).toBeNull()
      expect(bg.getAttribute('aria-hidden')).toBeNull()
      expect(document.body.style.overflow).toBe('')
      expect(document.body.style.pointerEvents).toBe('')

      // Reactivate MenuView -> must remain closed
      activeView.value = 'menu'
      await flushPromises()
      await nextTick()
      expect(document.body.querySelector('[data-slot="dropdown-menu-content"]')).toBeNull()

      // Switch to SelectView (uncontrolled defaultOpen=true)
      activeView.value = 'select'
      await flushPromises()
      await nextTick()
      await flushPromises()
      await nextTick()

      expect(document.body.querySelector('[data-slot="select-content"]')).toBeTruthy()
      expect(bg.getAttribute('aria-hidden')).toBe('true')
      expect(document.body.style.overflow).toBe('hidden')

      // Deactivate SelectView
      activeView.value = 'other'
      await flushPromises()
      await nextTick()
      await flushPromises()
      await nextTick()

      expect(document.body.querySelector('[data-slot="select-content"]')).toBeNull()
      expect(bg.getAttribute('aria-hidden')).toBeNull()
      expect(document.body.style.overflow).toBe('')
      expect(document.body.style.pointerEvents).toBe('')

      // Reactivate SelectView -> must remain closed
      activeView.value = 'select'
      await flushPromises()
      await nextTick()
      expect(document.body.querySelector('[data-slot="select-content"]')).toBeNull()
    } finally {
      hostWrapper.unmount()
      document.body.removeAttribute('style')
    }
  })

  it('closes one-way controlled :open="true" Dialog on KeepAlive deactivation without double-emitting update:open', async () => {
    const onUpdateOpen = vi.fn()
    const activeView = ref('oneway')

    const OneWayView = defineComponent({
      name: 'OneWayDialogView',
      components: { Dialog, DialogContent, DialogHeader, DialogTitle, DialogDescription },
      setup() {
        return { onUpdateOpen }
      },
      template: `
        <Dialog :open="true" @update:open="onUpdateOpen">
          <DialogContent>
            <DialogHeader>
              <DialogTitle>单向受控弹窗</DialogTitle>
              <DialogDescription>描述</DialogDescription>
            </DialogHeader>
          </DialogContent>
        </Dialog>
      `,
    })

    const OtherView = defineComponent({
      name: 'OtherView3',
      render: () => h('div', 'other'),
    })

    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () => (activeView.value === 'oneway' ? h(OneWayView, { key: 'oneway' }) : h(OtherView, { key: 'other' })),
          })
      },
    })

    const hostWrapper = mount(Host, { attachTo: document.body })
    try {
      await flushPromises()
      await nextTick()
      await flushPromises()
      await nextTick()

      expect(document.body.querySelector('[data-slot="dialog-content"]')).toBeTruthy()

      activeView.value = 'other'
      await flushPromises()
      await nextTick()
      await flushPromises()
      await nextTick()

      expect(document.body.querySelector('[data-slot="dialog-content"]')).toBeNull()
      expect(document.body.style.overflow).toBe('')
      expect(document.body.style.pointerEvents).toBe('')
      expect(onUpdateOpen).toHaveBeenCalledTimes(1)
      expect(onUpdateOpen).toHaveBeenCalledWith(false)
    } finally {
      hostWrapper.unmount()
      document.body.removeAttribute('style')
    }
  })
})
