import { monthDays, recentMonths } from './months';

describe('months', () => {
  it('lists UTC months across a new year', () => {
    expect(recentMonths(new Date('2027-01-31T23:30:00Z'), 3)).toEqual([
      '2027-01',
      '2026-12',
      '2026-11',
    ]);
  });

  it('charts a past month in full and the current one up to today', () => {
    const now = new Date('2028-03-05T10:00:00Z');
    expect(monthDays('2028-02', now)).toEqual({ from: '2028-02-01', to: '2028-02-29' });
    expect(monthDays('2028-03', now)).toEqual({ from: '2028-03-01', to: '2028-03-05' });
  });
});
