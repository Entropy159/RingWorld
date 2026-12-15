plugins {
    alias(ft.plugins.default) apply false
    alias(ft.plugins.fabric) apply false
}

stonecutter active "26.3"

// See https://stonecutter.kikugie.dev/wiki/config/params
stonecutter parameters {
    constants["sodium"] = true
    constants["iris"] = false
    constants["dh"] = false
    constants["c2me"] = false
    constants["worlds"] = false
    constants["colorlight"] = true

    swaps["mod_id"] = "\"${properties["mod.id"]}\";"
    swaps["mod_version"] = "\"${properties["mod.version"]}\";"
    swaps["minecraft"] = "\"${current.version}\";"
    swaps["entropylib"] = "\"${properties["deps.entropylib"]}\";"
}
