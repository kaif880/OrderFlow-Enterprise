import {
  Activity,
  AlertOctagon,
  Boxes,
  CreditCard,
  FileText,
  GitCompareArrows,
  PackageCheck,
  ShieldCheck,
  Warehouse,
  type LucideIcon,
} from 'lucide-react';
import type { NavItemConfig } from '../config/navigation';
import { EmptyState } from '../components/ui/EmptyState';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusBadge } from '../components/ui/StatusBadge';

const MODULE_ICONS: Record<string, LucideIcon> = {
  orders: PackageCheck,
  inventory: Boxes,
  warehouses: Warehouse,
  payments: CreditCard,
  transactions: GitCompareArrows,
  events: Activity,
  incidents: AlertOctagon,
  'audit-logs': FileText,
  'users-roles': ShieldCheck,
};

interface DomainModulePageProps {
  moduleConfig: NavItemConfig;
}

export function DomainModulePage({ moduleConfig }: DomainModulePageProps) {
  const Icon = MODULE_ICONS[moduleConfig.id] ?? PackageCheck;

  return (
    <div className="space-y-6">
      <PageHeader
        title={moduleConfig.label}
        description={moduleConfig.description}
        breadcrumbs={[
          { label: 'OrderFlow Enterprise', to: '/' },
          { label: moduleConfig.section },
          { label: moduleConfig.label },
        ]}
        badge={<StatusBadge status="PLANNED" label={moduleConfig.plannedPhase} />}
      />

      <EmptyState
        icon={Icon}
        title={`${moduleConfig.label} Data Not Yet Available`}
        description={`OrderFlow Enterprise is currently in Phase 1 (Project Foundation). Business endpoints and persistence schemas for ${moduleConfig.label} are intentionally not mocked and will be backed by ${moduleConfig.ownerService} in ${moduleConfig.plannedPhase}.`}
        phaseLabel={moduleConfig.plannedPhase}
        ownerService={moduleConfig.ownerService}
        plannedItems={moduleConfig.plannedCapabilities}
      />
    </div>
  );
}
