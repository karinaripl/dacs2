export const config = {
  appUrl: import.meta.env.VITE_DACS_APP_URL?.trim() || '',
  requestEndpoint: import.meta.env.VITE_DEMO_REQUEST_ENDPOINT?.trim() || '',
  contactEmail: import.meta.env.VITE_CONTACT_EMAIL?.trim() || '',
}
