import { landingFor } from './landing';

describe('landingFor', () => {
  it('sends each role to its own screen', () => {
    expect(landingFor(['RECEPTIONIST'])).toBe('/reception');
    expect(landingFor(['DOCTOR'])).toBe('/queue');
    expect(landingFor(['PATHOLOGIST'])).toBe('/laboratory');
    expect(landingFor(['RADIOGRAPHER'])).toBe('/radiology');
    expect(landingFor(['RADIOLOGIST'])).toBe('/radiology');
    expect(landingFor(['ACCOUNTANT'])).toBe('/catalogue');
    expect(landingFor(['CASHIER'])).toBe('/billing');
    expect(landingFor(['NURSE_AIDE'])).toBe('/home');
  });
});
