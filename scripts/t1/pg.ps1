$python = Get-Command python -ErrorAction Stop
& $python.Source (Join-Path $PSScriptRoot 'fixture.py') 'pg' @args
exit $LASTEXITCODE
