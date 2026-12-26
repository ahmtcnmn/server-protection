import { Routes, Route, Navigate } from 'react-router-dom';
import { Layout } from './components/Layout';
import { RequireAuth } from './components/RequireAuth';
import { DashboardPage } from './pages/DashboardPage';
import { AgentsListPage } from './pages/AgentsListPage';
import { AgentDetailPage } from './pages/AgentDetailPage';
import { EventsListPage } from './pages/EventsListPage';
import { DecisionsPage } from './pages/DecisionsPage';
import { SimulationPage } from './pages/SimulationPage';
import { AllowlistPage } from './pages/AllowlistPage';
import { LoginProtectionPage } from './pages/LoginProtectionPage';
import { VulnerabilitiesPage } from './pages/VulnerabilitiesPage';
import { VirtualPatchesPage } from './pages/VirtualPatchesPage';
import { SoftwarePage } from './pages/SoftwarePage';
import { RulesPage } from './pages/RulesPage';
import { LoginPage } from './pages/LoginPage';

function App() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route element={<RequireAuth />}>
        <Route element={<Layout />}>
          <Route path="/" element={<DashboardPage />} />
          <Route path="/agents" element={<AgentsListPage />} />
          <Route path="/agents/:agentId" element={<AgentDetailPage />} />
          <Route path="/events" element={<EventsListPage />} />
          <Route path="/vulnerabilities" element={<VulnerabilitiesPage />} />
          <Route path="/virtual-patches" element={<VirtualPatchesPage />} />
          <Route path="/software" element={<SoftwarePage />} />
          <Route path="/rules" element={<RulesPage />} />
          <Route path="/blocks" element={<DecisionsPage />} />
          <Route path="/simulation" element={<SimulationPage />} />
          <Route path="/allowlist" element={<AllowlistPage />} />
          <Route path="/login-protection" element={<LoginProtectionPage />} />
        </Route>
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}

export default App;
