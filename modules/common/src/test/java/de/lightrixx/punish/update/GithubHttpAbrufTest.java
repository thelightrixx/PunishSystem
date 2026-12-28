package de.lightrixx.punish.update;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

class GithubHttpAbrufTest {

    @Test
    void standardAbrufLehntHttpVorDemNetzwerkAb() {
        assertThrows(IllegalArgumentException.class, () -> GithubUpdateService.standardAbruf()
                .ladeBytes("http://api.github.com/repos/example/project/releases", 1024L));
    }

    @Test
    void standardAbrufErlaubtKeineFremdeHttpsDomain() {
        assertThrows(IllegalArgumentException.class, () -> GithubUpdateService.standardAbruf()
                .ladeBytes("https://api.github.com.evil.example/repos/example/project/releases", 1024L));
    }
}
