package dev.raoulrondinella.minecraftgate.runtime;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;

/**
 * Starts and stops the minecraft-&lt;world&gt; containers (and the backup job) through the socket-proxy:
 * only GET containers/minecraft-.../json and POST containers/minecraft-.../(start|stop). No exec, no swarm:
 * works the same on Unraid and in a Compose project.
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
        // t=60: Paper saves the world on stop, give it time
        docker.ok(docker.send("POST", "/containers/" + docker.name(name) + "/stop?t=60", null, Duration.ofSeconds(90)), "stop");
    }

    /** Starts a container that does a job and stops by itself (the backup): waits and returns the exit code. */
    public int runJob(String name, Duration timeout) throws IOException {
        start(name);
        Instant end = Instant.now().plus(timeout);
        while (Instant.now().isBefore(end)) {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
            JsonObject s = docker.ok(docker.send("GET", "/containers/" + docker.name(name) + "/json", null,
                    Duration.ofSeconds(5)), "inspect").json().getAsJsonObject().getAsJsonObject("State");
            if (!s.get("Running").getAsBoolean()) {
                return s.get("ExitCode").getAsInt();
            }
        }
        throw new IOException("job took longer than the maximum time");
    }

    /** Docker not configured (empty MC_GATE_DOCKER_ENDPOINT): every command fails with a clear message. */
    public static final ContainerRuntime OFF = new ContainerRuntime(null) {
        @Override
        public State state(String name) throws IOException {
            throw new IOException("docker not configured");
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
