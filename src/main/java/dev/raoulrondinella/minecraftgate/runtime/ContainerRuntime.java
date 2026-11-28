package dev.raoulrondinella.minecraftgate.runtime;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;

/**
 * Accende e spegne i container minecraft-&lt;mondo&gt; (e il lavoro di backup) tramite il socket-proxy:
 * solo GET containers/minecraft-.../json e POST containers/minecraft-.../(start|stop). Niente exec, niente swarm:
 * vale uguale su Unraid e su un progetto Compose.
 */
public class ContainerRuntime {
    public enum State { RUNNING, STOPPED, ABSENT }

    private final DockerHttp docker;

    public ContainerRuntime(DockerHttp docker) {
        this.docker = docker;
    }

    public State state(String name) throws IOException {
        DockerHttp.Response r = docker.send("GET", "/containers/" + docker.name(name) + "/json", null, Duration.ofSeconds(5));
        if (r.status() == 404) {
            return State.ABSENT;
        }
        JsonObject s = docker.ok(r, "inspect").json().getAsJsonObject().getAsJsonObject("State");
        return s.get("Running").getAsBoolean() ? State.RUNNING : State.STOPPED;
    }

    public void start(String name) throws IOException {
        docker.ok(docker.send("POST", "/containers/" + docker.name(name) + "/start", null, Duration.ofSeconds(30)), "start");
    }

    public void stop(String name) throws IOException {
        // t=60: Paper salva il mondo allo stop, gli si lascia il tempo
        docker.ok(docker.send("POST", "/containers/" + docker.name(name) + "/stop?t=60", null, Duration.ofSeconds(90)), "stop");
    }

    /** Accende un container che fa un lavoro e si ferma da solo (il backup): aspetta e rende l'exit code. */
    public int runJob(String name, Duration timeout) throws IOException {
        start(name);
        Instant end = Instant.now().plus(timeout);
        while (Instant.now().isBefore(end)) {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrotto", e);
            }
            JsonObject s = docker.ok(docker.send("GET", "/containers/" + docker.name(name) + "/json", null,
                    Duration.ofSeconds(5)), "inspect").json().getAsJsonObject().getAsJsonObject("State");
            if (!s.get("Running").getAsBoolean()) {
                return s.get("ExitCode").getAsInt();
            }
        }
        throw new IOException("lavoro oltre il tempo massimo");
    }

    /** Docker non configurato (MC_GATE_DOCKER_ENDPOINT vuoto): ogni comando fallisce con un messaggio chiaro. */
    public static final ContainerRuntime OFF = new ContainerRuntime(null) {
        @Override
        public State state(String name) throws IOException {
            throw new IOException("docker non configurato");
        }

        @Override
        public void start(String name) throws IOException {
            state(name);
        }

        @Override
        public void stop(String name) throws IOException {
            state(name);
        }

        @Override
        public int runJob(String name, Duration timeout) throws IOException {
            state(name);
            return -1;
        }
    };
}
