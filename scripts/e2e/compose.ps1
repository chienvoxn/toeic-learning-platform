$python = Get-Command python -ErrorAction Stop
& $python.Source (Join-Path $PSScriptRoot 'compose.py') @args
exit $LASTEXITCODE
