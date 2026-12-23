function readEnv(key: keyof ImportMetaEnv, fallback: string): string {
  const value = import.meta.env[key]
  if (typeof value === 'string' && value.trim().length > 0) {
    return value.trim()
  }
  return fallback
}

export const env = {
  apiBaseUrl: readEnv('VITE_API_BASE_URL', 'http://localhost:8080').replace(/\/+$/, ''),
  oidcAuthority: readEnv('VITE_OIDC_AUTHORITY', 'http://localhost:8080').replace(/\/+$/, ''),
  oidcClientId: readEnv('VITE_OIDC_CLIENT_ID', 'olivesmart-dev-public'),
  oidcRedirectUri: readEnv('VITE_OIDC_REDIRECT_URI', 'http://localhost:5173/auth/callback'),
  oidcPostLogoutRedirectUri: readEnv(
    'VITE_OIDC_POST_LOGOUT_REDIRECT_URI',
    'http://localhost:5173/login',
  ),
  oidcScope: readEnv(
    'VITE_OIDC_SCOPE',
    'openid profile email olivesmart.read olivesmart.write',
  ),
} as const
