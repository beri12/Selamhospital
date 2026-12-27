export const environment = {
  production: false,
  /** Shown in the sidebar; the same as package.json's. */
  version: '1.0.0',
  apiBase: '/api/v1',
  issuer: 'http://localhost:8090/realms/selam',
  clientId: 'selam-workstation',
  idleLockSeconds: 600,
  facilityMode: 'cloud' as 'cloud' | 'local'
};
