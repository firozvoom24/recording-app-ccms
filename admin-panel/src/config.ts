declare global {
  interface Window {
    __CCMS_CONFIG__?: {
      apiBaseUrl?: string;
    };
  }
}

export function getApiBaseUrl(): string {
  const runtimeUrl = window.__CCMS_CONFIG__?.apiBaseUrl?.trim();
  if (runtimeUrl) {
    return runtimeUrl.replace(/\/+$/, '');
  }
  const envUrl = (import.meta.env.VITE_API_BASE_URL as string | undefined)?.trim();
  if (envUrl) {
    return envUrl.replace(/\/+$/, '');
  }
  return 'http://localhost:8080';
}
