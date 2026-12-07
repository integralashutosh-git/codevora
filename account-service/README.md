# Account service

For local signup and login without a Config Server, run the following from this directory with JDK 21 or newer and the project's `common-lib` installed in your local Maven repository.

```powershell
.\mvnw.cmd -Pstandalone spring-boot:run
```

In IntelliJ IDEA, create a Maven run configuration with `account-service` as the working directory and `-Pstandalone spring-boot:run` as the command line. Select JDK 21 or newer for the Maven runner.

The standalone service listens on `http://127.0.0.1:9050/account`. Check `/account/actuator/health`. It uses an in-memory H2 database and generates a signing key on startup. Accounts and sessions are temporary. Stripe calls require your own Stripe configuration.

The full platform uses the normal Maven launch with a running Config Server. Set `CONFIG_SERVER_URL` if the server is somewhere other than `http://localhost:8888`.
