import { StrictMode } from 'react'
import ReactDOM from 'react-dom/client'
import { BrowserRouter } from 'react-router-dom'
import App from './App'
import { PreferencesProvider } from './Preferences'
import { ActionTooltip } from './ActionTooltip'
import './styles.css'
import './results.css'
import './theme.css'

ReactDOM.createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <BrowserRouter>
      <PreferencesProvider><App /><ActionTooltip /></PreferencesProvider>
    </BrowserRouter>
  </StrictMode>,
)
