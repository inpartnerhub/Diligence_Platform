"use client";

import {
  AlertOutlined,
  ApartmentOutlined,
  ApiOutlined,
  AuditOutlined,
  BankOutlined,
  CopyOutlined,
  DashboardOutlined,
  FileSearchOutlined,
  FileTextOutlined,
  FolderOpenOutlined,
  HeatMapOutlined,
  LogoutOutlined,
  ProjectOutlined,
  QuestionCircleOutlined,
  SettingOutlined,
  TeamOutlined,
  UnorderedListOutlined,
  UserOutlined,
} from "@ant-design/icons";
import { Avatar, Dropdown, Flex, Layout, Menu, Select, Typography, theme } from "antd";
import type { MenuProps } from "antd";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useLocale, useTranslations } from "next-intl";
import { useRef, useTransition, type ReactNode } from "react";

import { NotificationBell } from "@/features/notifications/NotificationBell";
import { setLocale } from "@/lib/actions/locale";
import type { NavKey } from "@/lib/auth/permissions";
import type { SessionUser } from "@/lib/auth/session-store";
import { brandColors } from "@/theme/themeConfig";

import { InPartnerLogo } from "./BrandMark";

const NAV: Record<Exclude<NavKey, "admin">, { href: string; icon: ReactNode }> = {
  projects: { href: "/", icon: <ProjectOutlined /> },
  dashboard: { href: "/dashboard", icon: <DashboardOutlined /> },
  requests: { href: "/requests", icon: <UnorderedListOutlined /> },
  dataRoom: { href: "/data-room", icon: <FolderOpenOutlined /> },
  findings: { href: "/findings", icon: <AlertOutlined /> },
  qna: { href: "/qna", icon: <QuestionCircleOutlined /> },
  reports: { href: "/reports", icon: <FileTextOutlined /> },
};

const ADMIN_NAV = [
  { key: "adminUsers", href: "/admin/users", icon: <TeamOutlined /> },
  { key: "adminOrganizations", href: "/admin/organizations", icon: <BankOutlined /> },
  { key: "adminGroups", href: "/admin/groups", icon: <ApartmentOutlined /> },
  { key: "adminTemplates", href: "/admin/templates", icon: <CopyOutlined /> },
  { key: "adminRiskMatrix", href: "/admin/risk-matrix", icon: <HeatMapOutlined /> },
  { key: "adminWebhooks", href: "/admin/webhooks", icon: <ApiOutlined /> },
  { key: "adminSearch", href: "/admin/search", icon: <FileSearchOutlined /> },
  { key: "adminAudit", href: "/admin/audit", icon: <AuditOutlined /> },
] as const;

export function AppShell({
  user,
  nav,
  children,
}: Readonly<{ user: SessionUser; nav: NavKey[]; children: ReactNode }>) {
  const t = useTranslations();
  const locale = useLocale();
  const pathname = usePathname();
  const router = useRouter();
  const [pending, startTransition] = useTransition();
  const logoutForm = useRef<HTMLFormElement>(null);
  const { token } = theme.useToken();

  const items: MenuProps["items"] = nav.map((key) => {
    if (key === "admin") {
      return {
        key: "admin",
        icon: <SettingOutlined />,
        label: t("nav.admin"),
        children: ADMIN_NAV.map((item) => ({
          key: item.href,
          icon: item.icon,
          label: <Link href={item.href}>{t(`nav.${item.key}`)}</Link>,
        })),
      };
    }
    const item = NAV[key];
    return { key: item.href, icon: item.icon, label: <Link href={item.href}>{t(`nav.${key}`)}</Link> };
  });

  const selected =
    [...Object.values(NAV).map((n) => n.href), ...ADMIN_NAV.map((n) => n.href)]
      .filter((href) =>
        href === "/" ? pathname === "/" || pathname.startsWith("/projects/") : pathname.startsWith(href),
      )
      .sort((a, b) => b.length - a.length)[0] ?? "/";

  const matchedNav = Object.entries(NAV).find(([, entry]) => entry.href === selected)?.[0];
  const matchedAdmin = ADMIN_NAV.find((entry) => entry.href === selected);
  const sectionLabel = pathname.startsWith("/profile")
    ? t("header.profile")
    : matchedAdmin
      ? `${t("nav.admin")} · ${t(`nav.${matchedAdmin.key}`)}`
      : matchedNav
        ? t(`nav.${matchedNav}`)
        : t("app.product");

  const initials = (user.name || user.email || "")
    .trim()
    .split(/[\s.@_-]+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((part) => part[0]!.toUpperCase())
    .join("");

  const userMenu: MenuProps["items"] = [
    { key: "profile", icon: <UserOutlined />, label: <Link href="/profile">{t("header.profile")}</Link> },
    { type: "divider" },
    {
      key: "logout",
      icon: <LogoutOutlined />,
      label: t("header.logout"),
      onClick: () => logoutForm.current?.requestSubmit(),
    },
  ];

  return (
    <Layout style={{ minHeight: "100vh", background: brandColors.canvas }}>
      <Layout.Sider
        breakpoint="lg"
        collapsedWidth={0}
        width={248}
        theme="light"
        className="inpartner-sider"
        style={{ background: brandColors.surface }}
      >
        <div className="inpartner-accent-bar" />
        <Link
          href="/"
          style={{
            display: "block",
            padding: "16px 20px 14px",
            borderBottom: `1px solid ${brandColors.borderSecondary}`,
            marginBottom: 8,
            textDecoration: "none",
          }}
        >
          <Flex vertical gap={6}>
            <InPartnerLogo height={28} />
            <Flex align="center" gap={6}>
              <span
                aria-hidden="true"
                style={{
                  width: 6,
                  height: 6,
                  borderRadius: "50%",
                  background: brandColors.gold,
                  display: "inline-block",
                }}
              />
              <Typography.Text
                style={{
                  fontSize: 11,
                  lineHeight: 1.3,
                  letterSpacing: "0.07em",
                  textTransform: "uppercase",
                  color: brandColors.textSecondary,
                  fontWeight: 600,
                }}
              >
                {t("app.product")}
              </Typography.Text>
            </Flex>
          </Flex>
        </Link>
        <Menu
          mode="inline"
          items={items}
          selectedKeys={[selected]}
          defaultOpenKeys={selected.startsWith("/admin") ? ["admin"] : []}
          style={{ borderInlineEnd: 0, background: brandColors.surface, flex: 1 }}
        />
        <div
          style={{
            padding: "14px 20px",
            borderTop: `1px solid ${brandColors.borderSecondary}`,
            background: "#fafcff",
          }}
        >
          <Flex align="center" gap={8}>
            <span
              aria-hidden="true"
              style={{
                width: 7,
                height: 7,
                borderRadius: "50%",
                background: brandColors.gold,
                boxShadow: `0 0 0 2px ${brandColors.goldSoft}`,
                flexShrink: 0,
              }}
            />
            <Typography.Text style={{ fontSize: 11.5, color: brandColors.textSecondary, fontWeight: 500 }}>
              {t("app.confidential")}
            </Typography.Text>
          </Flex>
        </div>
      </Layout.Sider>
      <Layout style={{ background: brandColors.canvas }}>
        <Layout.Header
          className="inpartner-header"
          style={{
            background: token.colorBgContainer,
            paddingInline: 24,
          }}
        >
          <Flex justify="space-between" align="center" gap={16} style={{ height: "100%" }}>
            <Flex align="center" gap={10}>
              <span
                aria-hidden="true"
                style={{
                  width: 4,
                  height: 18,
                  borderRadius: 2,
                  background: `linear-gradient(180deg, ${brandColors.primary} 0%, ${brandColors.gold} 100%)`,
                  display: "inline-block",
                }}
              />
              <Typography.Text strong style={{ color: brandColors.navy, fontSize: 14 }}>
                {sectionLabel}
              </Typography.Text>
            </Flex>
            <Flex align="center" gap={16}>
              <NotificationBell />
              <Select
                aria-label={t("header.language")}
                value={locale}
                loading={pending}
                size="small"
                style={{ width: 72 }}
                options={[
                  { value: "id", label: "ID" },
                  { value: "en", label: "EN" },
                ]}
                onChange={(value) =>
                  startTransition(async () => {
                    await setLocale(value);
                    router.refresh();
                  })
                }
              />
              <Dropdown menu={{ items: userMenu }} trigger={["click"]}>
                <Flex
                  align="center"
                  gap={8}
                  style={{
                    cursor: "pointer",
                    padding: "4px 12px 4px 6px",
                    borderRadius: 999,
                    background: brandColors.primaryTint,
                    border: `1px solid ${brandColors.border}`,
                  }}
                >
                  <Avatar
                    size="small"
                    icon={initials ? undefined : <UserOutlined />}
                    style={{
                      background: `linear-gradient(135deg, ${brandColors.primary} 0%, #4eb7d8 100%)`,
                      color: brandColors.surface,
                      fontSize: 11,
                      fontWeight: 700,
                    }}
                  >
                    {initials || undefined}
                  </Avatar>
                  <Typography.Text strong style={{ color: brandColors.navy, fontSize: 13 }}>
                    {user.name || user.email}
                  </Typography.Text>
                </Flex>
              </Dropdown>
              <form ref={logoutForm} action="/auth/logout" method="post" hidden />
            </Flex>
          </Flex>
        </Layout.Header>
        <Layout.Content style={{ padding: "24px 28px", background: brandColors.canvas }}>
          {children}
        </Layout.Content>
      </Layout>
    </Layout>
  );
}
