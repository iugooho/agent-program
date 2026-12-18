import { createApp } from 'vue'
import { createPinia } from 'pinia'

import App from './App.vue'
import router from './router'
import { installClientErrorReporter } from './telemetry/errors'
import { installTelemetry } from './telemetry/track'
import './assets/main.css'
import './assets/night-voyage.css'

installTelemetry()
installClientErrorReporter()

createApp(App).use(createPinia()).use(router).mount('#app')
