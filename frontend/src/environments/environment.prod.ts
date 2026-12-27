export const environment = {
  production: true,
  /** Shown in the sidebar; the same as package.json's. */
  version: '1.0.0',
  apiBase: '/api/v1',
  issuer: 'https://id.selam.health/realms/selam',
  clientId: 'selam-workstation',
  idleLockSeconds: 600,
  facilityMode: 'cloud' as 'cloud' | 'local'
};
