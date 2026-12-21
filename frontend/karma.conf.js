// Headless Chrome for CI. CHROME_BIN may point at any Chromium build.
// The @angular/build:karma builder adds its own framework and plugin.
module.exports = function (config) {
  config.set({
    basePath: '',
    frameworks: ['jasmine'],
    plugins: [require('karma-jasmine'), require('karma-chrome-launcher')],
    browsers: ['ChromeHeadlessNoSandbox'],
    customLaunchers: {
      ChromeHeadlessNoSandbox: { base: 'ChromeHeadless', flags: ['--no-sandbox'] }
    },
    reporters: ['progress'],
    singleRun: true,
    restartOnFileChange: false
  });
};
