Component({
  properties: {
    title: { type: String, value: '' },
    message: { type: String, value: '' },
    action: { type: String, value: '' },
    icon: { type: String, value: 'box' },
    busy: { type: Boolean, value: false },
  },
  methods: {
    retry() {
      this.triggerEvent('retry')
    },
  },
})
