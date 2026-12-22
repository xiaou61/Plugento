import { BrowserRouter } from 'react-router-dom';
import { AppProviders } from '@plugento/app-kit';
import { AdminRoutes } from './app/AdminRoutes';

/** 管理端入口：路由壳 + 统一 Provider（Query / Auth / Capabilities）。 */
export default function App() {
  return (
    <BrowserRouter basename="/admin">
      <AppProviders>
        <AdminRoutes />
      </AppProviders>
    </BrowserRouter>
  );
}
