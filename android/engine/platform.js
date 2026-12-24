// 每次运行都有独立的上下文不用注册插件也不动态拼接提示词
export const createScope = ctx => ({ ctx })
export const scopeTarget = subject => subject
export const renderContextSections = assembly => assembly.contexts

// 消息编号只在临时会话里用来区分消息
// 不拿它验证身份所以按顺序编号就够了
let serial = 0
export const randomUUID = () => `message-${++serial}`

// 请求传输出错就直接抛出异常不交给框架重试
export class LlmError extends Error {
  static fromFailure(failure) {
    return Object.assign(new LlmError(failure.message), { failure, code: failure.code })
  }
}
