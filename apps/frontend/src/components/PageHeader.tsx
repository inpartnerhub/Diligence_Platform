"use client";

import { Flex, Typography } from "antd";
import type { ReactNode } from "react";

import { brandColors } from "@/theme/themeConfig";

export function PageHeader({ title, extra }: Readonly<{ title: string; extra?: ReactNode }>) {
  return (
    <Flex justify="space-between" align="center" wrap gap={12} style={{ marginBottom: 16 }}>
      <Flex vertical gap={6}>
        <Typography.Title level={3} style={{ margin: 0, color: brandColors.navy }}>
          {title}
        </Typography.Title>
        <div
          aria-hidden="true"
          style={{
            width: 36,
            height: 3,
            borderRadius: 2,
            background: `linear-gradient(90deg, ${brandColors.primary} 0%, ${brandColors.primaryLight} 65%, ${brandColors.gold} 100%)`,
          }}
        />
      </Flex>
      {extra}
    </Flex>
  );
}
