#!/usr/bin/env bash
# Сборка игрового релиза и иконок; зависимости Destroy/Petrolpark на сайт не публикуются.
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$HOME/.gradle/local-tools/jdk21/Contents/Home}"
./libs.sh
./gradlew build --console=plain
VERSION=$(sed -n 's/^mod_version=//p' gradle.properties)
BRIDGE_VERSION=$(sed -n 's/^mod_version=//p' ../destroy-bridge-mod/gradle.properties)
rm -f destroy-extras-*.jar ../destroy-bridge-mod/destroy-bridge-*.jar
cp "build/bridge/destroy-bridge-$BRIDGE_VERSION.jar" ../destroy-bridge-mod/
cp "build/libs/destroy-extras-$VERSION.jar" .
ICONS="membrane_electrolyzer etching_bath membrane fluid_interface metallurgical_processor roasted_tetrahedrite roasted_sphalerite gangue iron_residue red_mud aluminum_hydroxide alumina cement_copper nickel_sulfide electronic_scrap precious_residue stabilized_tailings gas_tank_controller_compact gas_tank_controller_medium gas_tank_controller_large gas_pipe gas_valve gas_filling_station gas_cylinder_steel gas_cylinder_stainless_steel gas_cylinder_blue_steel centrifuge column_controller reactor_compressor reactor_controller reactor_cooler reactor_heater reactor_vacuum refrigerator uv_reactor_controller vat_uv_lamp"
bash "$PWD/../render-icons.sh" "$PWD" $(printf 'destroy_extras:%s ' $ICONS) --out "$PWD/icons" --size 192
shasum -a 256 "destroy-extras-$VERSION.jar" "../destroy-bridge-mod/destroy-bridge-$BRIDGE_VERSION.jar"
echo "Собраны оба JAR. Перед публикацией каталога обновите обе карточки и проверьте addon_check."
