import {
  InMemoryWebStorage,
  UserManager,
  WebStorageStateStore,
  type UserManagerSettings,
} from 'oidc-client-ts'
import { env } from '@/shared/lib/env'

let singletonManager: UserManager | null = null

export function createOidcSettings(): UserManagerSettings {
  return {
    authority: env.oidcAuthority,
    client_id: env.oidcClientId,
    redirect_uri: env.oidcRedirectUri,
    post_logout_redirect_uri: env.oidcPostLogoutRedirectUri,
    response_type: 'code',
    scope: env.oidcScope,
    // Keep access tokens strictly in memory; never persist tokens in localStorage.
    userStore: new WebStorageStateStore({ store: new InMemoryWebStorage() }),
    // Short-lived PKCE code_verifier / state / nonce for the redirect transaction only.
    stateStore: new WebStorageStateStore({ store: window.sessionStorage }),
    automaticSilentRenew: false,
    loadUserInfo: false,
    monitorSession: false,
  }
}

export function getOidcUserManager(): UserManager {
  if (!singletonManager) {
    singletonManager = new UserManager(createOidcSettings())
  }
  return singletonManager
}
