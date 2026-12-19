export const environment = {
  production: false,
  apiBase: '/api/v1',
  issuer: 'http://localhost:8090/realms/selam',
  clientId: 'selam-workstation',
  idleLockSeconds: 600,
  facilityMode: 'cloud' as 'cloud' | 'local'
};
