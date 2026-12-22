package com.thenathe.vibrancyvulkanized.ambient;

/** Both arrays are laid out like an {@link AmbientTile}. Null if there is nothing new. */
record AmbientResult(long section, byte[] levels, byte[] bounce) {
}
