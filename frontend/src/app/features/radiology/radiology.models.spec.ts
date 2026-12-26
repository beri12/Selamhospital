import { instantAt, wallClock } from './radiology.models';

describe('instantAt', () => {
  it('reads a time as the branch clock shows it, wherever the screen is', () => {
    expect(instantAt('2027-01-05', '09:10', 'Africa/Addis_Ababa')).toBe('2027-01-05T06:10:00.000Z');
    expect(instantAt('2027-01-05', '00:30', 'Africa/Addis_Ababa')).toBe('2027-01-04T21:30:00.000Z');
    expect(instantAt('2027-07-01', '09:00', 'Europe/London')).toBe('2027-07-01T08:00:00.000Z');
    expect(instantAt('2027-01-15', '09:00', 'Europe/London')).toBe('2027-01-15T09:00:00.000Z');
    expect(instantAt('2027-01-05', '09:10', 'Asia/Dubai')).toBe('2027-01-05T05:10:00.000Z');
  });

  it('gives back the same clock time it was given', () => {
    const at = instantAt('2027-03-28', '14:45', 'Europe/London');
    expect(wallClock(at, 'Europe/London')).toEqual({ date: '2027-03-28', time: '14:45' });
    expect(wallClock('2027-01-05T06:10:00Z', 'Africa/Addis_Ababa')).toEqual({ date: '2027-01-05', time: '09:10' });
  });
});
