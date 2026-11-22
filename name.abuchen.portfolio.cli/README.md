# Portfolio Performance Headless CLI (`portfolio-cli`)

A standalone, headless command-line interface built directly on Portfolio Performance's core module (`name.abuchen.portfolio`) to read, inspect, analyze, convert, and modify Portfolio Performance files in **XML** and **binary** (compressed and AES-encrypted) formats.

The packaged distributions for **Linux** (`x86_64`, `aarch64`) and **Windows** (`x86_64`) bundle a dedicated Zulu Java 21 runtime, so **no system-wide JRE installation is required**.

## Supported File Formats

| CLI format | Extension | Description |
|---|---|---|
| `xml` | `.xml` | Plain XML with XPath relative references |
| `xml-id` | `.xml` | Plain XML with `id` attributes |
| `xml-zip` | `.zip` | ZIP-compressed XML |
| `xml-aes256` | `.portfolio` | AES-256 encrypted XML |
| `xml-aes128` | `.portfolio` | AES-128 encrypted XML |
| `binary` | `.portfolio` | Compressed binary Protocol Buffers (`PPPBV1`) |
| `binary-aes256` | `.portfolio` | AES-256 encrypted binary Protocol Buffers |

## Quick Start

### Linux

```bash
tar -xzf PortfolioPerformanceCLI-<version>-linux-x86_64.tar.gz
./portfolio-cli/portfolio-cli --help
```

### Windows (`cmd.exe` or PowerShell)

```powershell
Expand-Archive PortfolioPerformanceCLI-<version>-win32-x86_64.zip -DestinationPath .
.\portfolio-cli\portfolio-cli.cmd --help
```

(When added to `PATH`, run `portfolio-cli ...` directly on both Linux and Windows.)

## Common Examples

### Create a new portfolio file (XML or binary)

```bash
# Plain XML
portfolio-cli init my.xml --base-currency EUR --account Checking --portfolio Depot

# Compressed binary (.portfolio)
portfolio-cli init my.portfolio --base-currency USD --account Cash --portfolio Broker

# AES-256 encrypted binary (.portfolio)
PP_PWD="secret" portfolio-cli init secure.portfolio --format binary-aes256 --password-env PP_PWD
```

### Inspect & validate files

```bash
portfolio-cli info my.portfolio
portfolio-cli --json info my.xml
portfolio-cli validate my.portfolio --strict
```

### Convert between XML and binary formats

```bash
# XML -> Binary
portfolio-cli convert my.xml my.portfolio

# Binary -> XML with ID references
portfolio-cli convert my.portfolio my-id.xml --format xml-id

# Decrypt encrypted binary -> plain XML
portfolio-cli convert secure.portfolio plain.xml --password-env PP_PWD

# Encrypt XML -> AES-256 binary
portfolio-cli convert my.xml secure.portfolio --format binary-aes256 --new-password-env PP_PWD
```

### Read & analyze portfolio data

```bash
portfolio-cli accounts list my.portfolio
portfolio-cli portfolios list my.portfolio
portfolio-cli securities list my.portfolio --search Apple
portfolio-cli watchlists list my.portfolio
portfolio-cli watchlists list my.portfolio "Tech Stocks"
portfolio-cli prices list my.portfolio AAPL --from 2024-01-01
portfolio-cli transactions list my.portfolio --type BUY --json
portfolio-cli holdings my.portfolio --date 2025-12-31 --json
portfolio-cli performance my.portfolio --from 2025-01-01 --to 2025-12-31 --json
portfolio-cli trades my.portfolio --status closed --json
```

### Modify portfolio files (persisted atomically)

All mutation commands preserve the original file format by default, or accept `-o/--output <file>`, `-f/--format <fmt>`, and `--backup`.

```bash
# Add entities
portfolio-cli accounts add my.portfolio --name "Broker Cash" --currency EUR
portfolio-cli portfolios add my.portfolio --name "Main Depot" --reference-account "Broker Cash"
portfolio-cli securities add my.portfolio --name "Apple Inc." --isin US0378331005 --ticker AAPL --currency USD

# Manage watchlists
portfolio-cli watchlists create my.portfolio "Tech Stocks"
portfolio-cli watchlists add my.portfolio "Tech Stocks" AAPL
portfolio-cli watchlists remove my.portfolio "Tech Stocks" AAPL
portfolio-cli watchlists delete my.portfolio "Tech Stocks"

# Add or batch-import historical prices (CSV or JSON)
portfolio-cli prices add my.portfolio AAPL --date 2025-01-15 --value 230.50 --latest
portfolio-cli prices import my.portfolio AAPL --input aapl-prices.csv

# Record transactions
portfolio-cli transactions add-account my.portfolio \
  --account "Broker Cash" --type DEPOSIT --date 2025-01-10 --amount 5000.00

portfolio-cli transactions add-portfolio my.portfolio \
  --portfolio "Main Depot" --account "Broker Cash" --type BUY --security AAPL \
  --date 2025-01-15 --shares 10 --amount 2310.00 --fees 5.00

# Export CSV or JSON
portfolio-cli export transactions my.portfolio -o transactions.csv
portfolio-cli export json my.portfolio -o snapshot.json
```

## Building from Source

```bash
# Compile and run CLI tests
mvn -f portfolio-app/pom.xml verify -Plocal-dev \
  -pl :portfolio-target-definition,:name.abuchen.portfolio.pdfbox1,:name.abuchen.portfolio.pdfbox3,:name.abuchen.portfolio,:name.abuchen.portfolio.cli,:name.abuchen.portfolio.junit,:name.abuchen.portfolio.cli.tests -am

# Build standalone Linux & Windows distributions (with bundled Zulu JRE 21)
mvn -f portfolio-app/pom.xml package -Plocal-dev,cli-product \
  -pl :portfolio-target-definition,:name.abuchen.portfolio.pdfbox1,:name.abuchen.portfolio.pdfbox3,:name.abuchen.portfolio,:name.abuchen.portfolio.cli,:name.abuchen.portfolio.cli.feature,:portfolio-cli-product -am
```

The standalone archives are generated in `portfolio-cli-product/target/dist/`:
- `PortfolioPerformanceCLI-<version>-linux-x86_64.tar.gz`
- `PortfolioPerformanceCLI-<version>-linux-aarch64.tar.gz`
- `PortfolioPerformanceCLI-<version>-win32-x86_64.zip`
