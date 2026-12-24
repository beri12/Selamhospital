// Runs before every unit-test file. Jasmine removed spyOn spies after each test on its own; Vitest leaves
// them in place, so a spy's calls would leak into the next test. Real timers come back for the same reason.
afterEach(() => {
  vi.restoreAllMocks();
  vi.useRealTimers();
});
