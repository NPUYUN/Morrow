Page({
  data: {
    selected: 'ALL',
    tabs: [
      { id: 'ALL', name: '全部' },
      { id: 'PENDING', name: '待付款' },
      { id: 'SHIPPED', name: '待收货' },
      { id: 'COMPLETED', name: '已完成' },
    ],
  },
  onLoad(options: Record<string, string | undefined>) {
    if (['ALL', 'PENDING', 'SHIPPED', 'COMPLETED'].includes(options.status || ''))
      this.setData({ selected: options.status! })
  },
  select(event: WechatMiniprogram.BaseEvent) {
    const selected = String(event.currentTarget.dataset.id)
    if (this.data.tabs.some((tab) => tab.id === selected)) this.setData({ selected })
  },
})
