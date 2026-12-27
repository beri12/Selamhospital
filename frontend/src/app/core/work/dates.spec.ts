import { addMonths, ago, duration, localDate, monthDays } from './dates';

describe('dates', () => {
  it("takes the day from the branch's clock", () => {
    const late = new Date('2027-01-04T22:30:00Z');
    expect(localDate(late, 'Africa/Addis_Ababa')).toBe('2027-01-05');
    expect(localDate(late, 'UTC')).toBe('2027-01-04');
  });

  it('fills whole weeks around a month, Monday first', () => {
    const january = monthDays('2027-01-15');
    expect(january[0]).toBe('2026-12-28');
    expect(january[january.length - 1]).toBe('2027-01-31');
    expect(january.length % 7).toBe(0);
    // Four weeks exactly: no empty row is added.
    expect(monthDays('2027-02-01').length).toBe(28);
    expect(addMonths('2027-01-31', 1)).toBe('2027-02-01');
  });

  it('says how long in words', () => {
    expect(duration(12 * 60_000)).toBe('12 min');
    expect(duration(65 * 60_000)).toBe('1 h 05 min');
    expect(duration(-5)).toBe('0 min');
    const now = new Date('2027-01-04T10:00:00Z');
    expect(ago('2027-01-04T09:59:40Z', now)).toBe('Just now');
    expect(ago('2027-01-04T07:00:00Z', now)).toBe('3 h ago');
    expect(ago('2027-01-03T08:00:00Z', now)).toBe('Yesterday');
  });
});
