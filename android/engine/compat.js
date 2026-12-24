// 只补齐单轮对话处理结构化数据所需的功能
// 不依赖宿主的网络和文件接口也不需要计时器或桌面端的全局变量
export class AbortSignal {
  constructor() {
    this.aborted = false
  }
  throwIfAborted() {
    if (this.aborted) throw this.reason
  }
}

export class AbortController {
  constructor() {
    this.signal = new AbortSignal()
  }
  abort(reason) {
    if (this.signal.aborted) return
    this.signal.aborted = true
    this.signal.reason = reason
  }
}

export const structuredClone = value => JSON.parse(JSON.stringify(value))
export const AggregateError =
  globalThis.AggregateError ??
  class extends Error {
    constructor(errors, message) {
      super(message)
      this.errors = errors
    }
  }

// 只在当前引擎缺少这个方法时才补上
function fallback(target, key, value) {
  if (!target[key]) Object.defineProperty(target, key, { value, configurable: true, writable: true })
}

fallback(Promise, 'withResolvers', () => {
  let resolve, reject
  const promise = new Promise((yes, no) => {
    resolve = yes
    reject = no
  })
  return { promise, resolve, reject }
})
fallback(Object, 'hasOwn', (target, key) => Object.prototype.hasOwnProperty.call(target, key))
fallback(Array.prototype, 'at', function (index) {
  const i = Math.trunc(index) || 0
  return this[i < 0 ? this.length + i : i]
})
fallback(Array.prototype, 'toReversed', function () {
  return this.slice().reverse()
})
