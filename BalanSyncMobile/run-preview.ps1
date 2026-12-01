param([switch]$Demo)
$ErrorActionPreference = 'Stop'
$arguments = @('-f', (Join-Path $PSScriptRoot 'pom.xml'), 'javafx:run')
if ($Demo) { $arguments += '-Djavafx.args=--demo' }
& mvn @arguments
exit $LASTEXITCODE
