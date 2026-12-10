# New Data Comparator em Java

Use JDK 21 e Maven instalados na distribuição Linux do WSL. A partir de `javacode/`, empacote o JAR e prepare o JSON e a planilha de trabalho.

```bash
mvn -f ../../oracle-heartbeat/javacode/pom.xml install
mvn package
mkdir -p config
cp -i ../examples/conexoes.exemplo.json config/conexoes.json
cp -i ../examples/tabelas.exemplo.xlsx config/tabelas.xlsx
```

Edite o JSON e a planilha conforme o [contrato comum](../CONTRATO.md). Execute em um terminal para digitar as credenciais com entrada oculta.

```bash
java -jar target/data-comparator-0.1.0.jar --config config/conexoes.json
```

O primeiro comando instala o heartbeat do projeto irmão no repositório Maven local. Se ele estiver em outra pasta, ajuste o caminho. O Maven empacota essa biblioteca e as outras dependências no JAR final. O Oracle JDBC conecta ao Oracle, o Apache POI lê a planilha e o Jackson lê a configuração JSON e escreve as chaves do log. O modo Thin dispensa Oracle Client. Para alias TNS no modo Thin, use `oracle_config_dir` para apontar para a pasta do perfil Oracle Net.

## Autenticação RADIUS

Defina `oracle_authentication` como `radius`. No modo padrão Thin, o programa configura a propriedade JDBC `oracle.net.authentication_services=(RADIUS)` nas duas conexões.

Se o ambiente exigir `oracle_mode` igual a `thick`, instale as bibliotecas OCI para Linux na distribuição WSL e configure o caminho delas no ambiente do processo Java. Aponte `TNS_ADMIN` para o diretório do `sqlnet.ora`. O [sqlnet.ora de exemplo](../examples/oracle-net/sqlnet.ora) mostra a configuração RADIUS. O terminal pede uma credencial por conexão.
