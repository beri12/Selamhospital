import { landingFor } from './landing';

describe('landingFor', () => {
  it('sends each role to its own screen', () => {
    expect(landingFor(['RECEPTIONIST'])).toBe('/reception');
    expect(landingFor(['DOCTOR'])).toBe('/queue');
    expect(landingFor(['PATHOLOGIST'])).toBe('/laboratory');
    expect(landingFor(['CASHIER'])).toBe('/home');
  });
});
