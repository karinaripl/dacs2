/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_DACS_APP_URL?: string
  readonly VITE_DEMO_REQUEST_ENDPOINT?: string
  readonly VITE_CONTACT_EMAIL?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
