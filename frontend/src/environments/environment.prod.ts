export const environment = {
  production: true,
  apiBase: '/api/v1',
  issuer: 'https://id.selam.health/realms/selam',
  clientId: 'selam-workstation',
  idleLockSeconds: 600,
  facilityMode: 'cloud' as 'cloud' | 'local'
};
