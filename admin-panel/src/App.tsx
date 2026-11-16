import React, { useEffect, useState } from 'react';
import {
  FileAudio,
  History,
  LayoutDashboard,
  LogOut,
  ShieldCheck,
  Smartphone,
  Users,
} from 'lucide-react';
import { apiClient, loadStoredSession } from './api/client';
import { AuditLogsView } from './components/AuditLogsView';
import { DashboardView } from './components/DashboardView';
import { DevicesView } from './components/DevicesView';
import { LoginView } from './components/LoginView';
import { RecordingsView } from './components/RecordingsView';
import { UsersView } from './components/UsersView';
import { getApiBaseUrl } from './config';
import type { AuthSession } from './types';

type TabKey = 'dashboard' | 'recordings' | 'users' | 'devices' | 'audit';

export const App: React.FC = () => {
  const [session, setSession] = useState<AuthSession | null>(() => loadStoredSession());
  const [activeTab, setActiveTab] = useState<TabKey>('recordings');

  useEffect(() => {
    apiClient.setSessionObserver((next) => setSession(next));
  }, []);

  if (!session) {
    return <LoginView onSuccess={(s) => setSession(s)} />;
  }

  const isSuperAdmin = session.roles.includes('SUPER_ADMIN');
  const isAdmin = isSuperAdmin || session.roles.includes('ADMIN');
  const isManager = session.roles.includes('MANAGER');
  const hasPortalAccess = isAdmin || isManager;

  if (!hasPortalAccess) {
    return (
      <div className="login-page">
        <div className="login-box">
          <h2 className="card-title">Portal Access Restricted</h2>
          <div className="alert alert-error">
            Signed in as {session.email} ({session.roles.join(', ')}). Only SUPER_ADMIN, ADMIN, or
            MANAGER accounts can access the CCMS Admin Panel.
          </div>
          <button className="btn btn-primary" onClick={() => void apiClient.logout()}>
            <LogOut size={15} />
            Sign Out
          </button>
        </div>
      </div>
    );
  }

  const isManagerOnly = !isAdmin && isManager;

  const navItems: { key: TabKey; label: string; icon: React.ReactNode; visible: boolean }[] = [
    {
      key: 'recordings',
      label: isManagerOnly ? 'Team Recordings' : 'Recordings & Audio',
      icon: <FileAudio size={17} />,
      visible: true,
    },
    {
      key: 'users',
      label: isManagerOnly ? 'My Team' : 'Users & Permissions',
      icon: <Users size={17} />,
      visible: true,
    },
    {
      key: 'devices',
      label: isAdmin ? 'Devices & Tokens' : 'Devices',
      icon: <Smartphone size={17} />,
      visible: true,
    },
    {
      key: 'dashboard',
      label: 'Overview',
      icon: <LayoutDashboard size={17} />,
      visible: true,
    },
    {
      key: 'audit',
      label: 'Audit Logs',
      icon: <History size={17} />,
      visible: isAdmin,
    },
  ];

  return (
    <div className="app-shell">
      <aside className="sidebar">
        <div className="brand">
          <div className="brand-mark">
            <ShieldCheck size={20} />
          </div>
          <div>
            <div className="brand-title">CCMS Admin</div>
            <div className="brand-sub">
              {isSuperAdmin ? 'Super Admin' : isAdmin ? 'Administrator' : 'Manager Portal'}
            </div>
          </div>
        </div>

        <nav className="nav-list">
          {navItems
            .filter((item) => item.visible)
            .map((item) => (
              <button
                key={item.key}
                className={`nav-item ${activeTab === item.key ? 'active' : ''}`}
                onClick={() => setActiveTab(item.key)}
              >
                {item.icon}
                {item.label}
              </button>
            ))}
        </nav>

        <div className="sidebar-footer">
          <div style={{ fontSize: 13, fontWeight: 600 }}>{session.full_name}</div>
          <div className="muted">{session.email}</div>
          <div className="api-pill">{getApiBaseUrl()}</div>
          <button className="btn btn-sm" onClick={() => void apiClient.logout()}>
            <LogOut size={14} />
            Sign Out
          </button>
        </div>
      </aside>

      <div className="main-area">
        <header className="topbar">
          <div className="topbar-title">
            {navItems.find((n) => n.key === activeTab)?.label}
          </div>
          <div className="topbar-meta">
            {session.roles.map((r) => (
              <span
                key={r}
                className={`badge ${
                  r === 'SUPER_ADMIN'
                    ? 'badge-violet'
                    : r === 'ADMIN'
                      ? 'badge-cyan'
                      : 'badge-amber'
                }`}
              >
                {r}
              </span>
            ))}
          </div>
        </header>

        <main className="content">
          {activeTab === 'dashboard' && <DashboardView />}
          {activeTab === 'recordings' && (
            <RecordingsView isAdmin={isAdmin} isManagerOnly={isManagerOnly} />
          )}
          {activeTab === 'users' && (
            <UsersView
              isSuperAdmin={isSuperAdmin}
              isAdmin={isAdmin}
              currentUserId={session.user_id}
            />
          )}
          {activeTab === 'devices' && <DevicesView isAdmin={isAdmin} />}
          {activeTab === 'audit' && isAdmin && <AuditLogsView />}
        </main>
      </div>
    </div>
  );
};

export default App;
