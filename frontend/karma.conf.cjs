/** Run real Angular templates with a headless Chromium test browser. */
module.exports = function(config) {
  config.set({ basePath: '', frameworks: ['jasmine', '@angular-devkit/build-angular'], plugins: [require('karma-jasmine'), require('karma-chrome-launcher'), require('karma-coverage'), require('@angular-devkit/build-angular/plugins/karma')], reporters: ['progress'], browsers: ['ChromeHeadless'], customLaunchers: { ChromeHeadless: { base: 'Chrome', flags: ['--headless', '--no-sandbox', '--disable-dev-shm-usage'] } }, singleRun: true, restartOnFileChange: true });
};
