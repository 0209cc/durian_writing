// One isolated context per run; no plugin registry or dynamic prompt sections.
export const createScope = ctx => ({ ctx })
export const scopeTarget = subject => subject
export const renderContextSections = assembly => assembly.contexts

// DSH message identities are internal to an ephemeral session, not security
// tokens. No crypto or platform-specific random number generator is needed.
let serial = 0
export const randomUUID = () => `message-${++serial}`

// Transport errors in this adapter are thrown, never retried via Cordis.
export class LlmError extends Error {
  static fromFailure(failure) {
    return Object.assign(new LlmError(failure.message), { failure, code: failure.code })
  }
}
