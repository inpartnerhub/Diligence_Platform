import type { ThemeConfig } from "antd";

/**
 * InPartner Advisory brand palette (inpartnerglobal.com): crisp light surfaces, primary blue #1976d3,
 * sky blue accent #3f9bf6, deep ink #030917, and warm champagne gold #f9d67c.
 */
export const brandColors = {
  primary: "#1976d3",
  primaryLight: "#3f9bf6",
  primaryDark: "#145da8",
  primaryTint: "#eef5fd",
  primaryTintHover: "#e0eefc",
  gold: "#f9d67c",
  goldSoft: "#fdf6e3",
  goldBorder: "#edd080",
  goldText: "#8a6100",
  navy: "#030917",
  text: "#1e293b",
  textSecondary: "#526480",
  canvas: "#f5f8fc",
  surface: "#ffffff",
  border: "#d7e2f0",
  borderSecondary: "#e6edf6",
} as const;

/** Design tokens shared by every page. Change brand values here, not in components. */
export const themeConfig: ThemeConfig = {
  cssVar: { key: "diligence" },
  // Plain class names, so the stylesheet extracted at build time (scripts/extract-antd-css.mjs) matches at runtime.
  hashed: false,
  token: {
    colorPrimary: brandColors.primary,
    colorInfo: brandColors.primary,
    colorLink: brandColors.primary,
    colorLinkHover: brandColors.primaryLight,
    colorLinkActive: brandColors.primaryDark,
    colorTextHeading: brandColors.navy,
    colorText: brandColors.text,
    colorTextSecondary: brandColors.textSecondary,
    colorBgLayout: brandColors.canvas,
    colorBgContainer: brandColors.surface,
    colorBgElevated: brandColors.surface,
    colorBorder: brandColors.border,
    colorBorderSecondary: brandColors.borderSecondary,
    borderRadius: 8,
    borderRadiusLG: 12,
    borderRadiusSM: 6,
    fontFamily:
      "-apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, 'Helvetica Neue', Arial, 'Noto Sans', sans-serif",
  },
  components: {
    Layout: {
      bodyBg: brandColors.canvas,
      headerBg: brandColors.surface,
      siderBg: brandColors.surface,
      triggerBg: brandColors.surface,
      triggerColor: brandColors.primary,
      headerHeight: 64,
    },
    Menu: {
      itemBg: brandColors.surface,
      subMenuItemBg: "#f8fbff",
      itemColor: "#334155",
      itemHoverColor: brandColors.primary,
      itemHoverBg: "#f0f6fc",
      itemSelectedColor: brandColors.primary,
      itemSelectedBg: "#e8f2fc",
      itemBorderRadius: 8,
      itemMarginInline: 10,
      itemHeight: 40,
    },
    Card: {
      colorBgContainer: brandColors.surface,
      colorBorderSecondary: brandColors.borderSecondary,
      headerBg: brandColors.surface,
      borderRadiusLG: 12,
      paddingLG: 20,
    },
    Table: {
      headerBg: "#f4f8fd",
      headerColor: brandColors.navy,
      rowHoverBg: "#f6faff",
      borderColor: brandColors.borderSecondary,
      headerSplitColor: "#dce6f2",
      cellPaddingBlock: 13,
      cellPaddingInline: 16,
    },
    Input: {
      activeShadow: "0 0 0 3px rgba(25, 118, 211, 0.12)",
    },
    Select: {
      activeOutlineColor: "rgba(25, 118, 211, 0.12)",
    },
    Button: {
      primaryShadow: "0 2px 6px rgba(25, 118, 211, 0.22)",
      defaultBorderColor: "#d3dfee",
      borderRadius: 8,
      fontWeight: 500,
    },
    Tabs: {
      inkBarColor: brandColors.primary,
      itemSelectedColor: brandColors.primary,
      itemHoverColor: brandColors.primaryLight,
      itemColor: brandColors.textSecondary,
    },
    Progress: {
      defaultColor: brandColors.primary,
    },
    Tag: {
      borderRadiusSM: 6,
    },
  },
};

/** Risk level colors from PRD Appendix A (green / yellow / orange / red). */
export const riskColors = {
  LOW: "#389e0d",
  MEDIUM: "#d4b106",
  HIGH: "#d46b08",
  CRITICAL: "#cf1322",
} as const;
