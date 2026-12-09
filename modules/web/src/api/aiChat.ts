import ajax from './axios'
import type { LeagdoApiResponse } from './api'

export interface ChatMessage {
  id?: string
  attachments?: {
    name: string
    mimeType: string
    size: number
    imagePath?: string
  }[]
  isUser: boolean
  text: string
  streaming: boolean
  canLoadMore: boolean
  steps: { id: string; title: string; state: string; summary?: string }[]
  books: { name: string; author: string; originName: string }[]
  images: { path: string; prompt: string }[]
}
export interface ChatState {
  revision?: string
  baseRevision?: string | null
  reset?: boolean
  conversationId: string | null
  conversationTitle?: string | null
  waiting: boolean
  supplierId: string
  model?: string
  personaId: string
  agent?: 'local' | 'hermes'
  hermesProtocol?: 'Runs' | 'Responses' | null
  hermesPending?: boolean
  hermesStopping?: boolean
  hermesNotice?: string | null
  messages: ChatMessage[]
}
export interface ChatConfig {
  hermesAuthorized?: boolean
  suppliers: {
    id: string
    name: string
    model: string
    models?: string[]
    modelError?: string
  }[]
  personas: { id: string; name: string }[]
  supplierId: string
  personaId: string
}
export interface ChatHistory {
  id: string
  title: string
  updatedAt: number
}
const unwrap = <T>(result: LeagdoApiResponse<T>): T => {
  if (!result.isSuccess) throw new Error(result.errorMsg || 'AI 对话操作失败')
  return result.data
}
const webKey = () => `legadoHermesAccess:${ajax.defaults.baseURL}`

export const setHermesWebAccess = (code: string) => {
  if (code) sessionStorage.setItem(webKey(), code)
  else sessionStorage.removeItem(webKey())
}

const chatHeaders = () => {
  const code = sessionStorage.getItem(webKey())
  return code ? { Authorization: `Bearer ${code}` } : undefined
}

export const getChatConfig = async (signal: AbortSignal) =>
  unwrap(
    (
      await ajax.get<LeagdoApiResponse<ChatConfig>>('getAiChatConfig', {
        signal,
        headers: chatHeaders(),
      })
    ).data,
  )
export const getChatState = async (signal: AbortSignal, revision?: string) =>
  unwrap(
    (
      await ajax.get<LeagdoApiResponse<ChatState>>('getAiChat', {
        signal,
        headers: chatHeaders(),
        params: { revision },
      })
    ).data,
  )
export const getChatHistory = async (signal: AbortSignal) =>
  unwrap(
    (
      await ajax.get<LeagdoApiResponse<ChatHistory[]>>('getAiChatHistory', {
        signal,
        headers: chatHeaders(),
      })
    ).data,
  )
export const chatAction = async (
  action: string,
  data: Record<string, unknown>,
  signal: AbortSignal,
) =>
  unwrap(
    (
      await ajax.post<LeagdoApiResponse<ChatState>>(
        'aiChat',
        { action, ...data },
        { signal, headers: chatHeaders() },
      )
    ).data,
  )
