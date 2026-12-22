package com.thenathe.vibrancyvulkanized.rt;

import net.minecraft.core.SectionPos;

/** A lamp in the section at {@code section} and how far it is from the one that it is wanted for, squared. */
record TracedLamp(SectionPos section, SectionSurfaces.Lamp lamp, float distance) {
}
