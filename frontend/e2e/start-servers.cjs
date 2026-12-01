/** Start the real backend and Angular development proxy for browser journeys. */
const { spawn } = require('node:child_process');
const path = require('node:path');
const os = require('node:os');
const node16 = process.env.ANGULAR_NODE || path.join(os.homedir(), 'sdk/node16/bin/node');
const children = [
  spawn('mvn', ['-f', '../backend/pom.xml', 'spring-boot:run'], { stdio: 'inherit', env: process.env }),
  spawn(node16, ['node_modules/@angular/cli/bin/ng.js', 'serve', '--host', '0.0.0.0', '--proxy-config', 'proxy.conf.cjs'], { stdio: 'inherit', env: process.env })
];
/** Stop only processes started by this launcher. */
function stop() { for (const child of children) child.kill('SIGTERM'); }
process.on('SIGTERM', stop);
process.on('SIGINT', stop);
for (const child of children) child.on('error', error => { console.error(error.message); stop(); process.exitCode = 1; });
