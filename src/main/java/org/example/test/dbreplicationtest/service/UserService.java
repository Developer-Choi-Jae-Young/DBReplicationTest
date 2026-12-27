package org.example.test.dbreplicationtest.service;

import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.example.test.dbreplicationtest.entity.User;
import org.example.test.dbreplicationtest.repository.UserRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserService {
    private final UserRepository userRepository;

    @Transactional(readOnly = true)
    public long count() {
        return userRepository.count();
    }

    @Transactional(readOnly = true)
    public List<Long> findIds(int limit) {
        return userRepository.findIds(PageRequest.of(0, limit));
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void saveBatch(List<User> users) {
        userRepository.saveAll(users);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int populateMissingCreateTimes(LocalDateTime windowStart, long windowSeconds) {
        return userRepository.populateMissingCreateTimes(windowStart, windowSeconds);
    }
}
