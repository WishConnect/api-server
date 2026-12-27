package com.wishconnect.domain.notification.scheduler;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.wishconnect.domain.notification.service.NotificationService;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.repository.ScholarshipRepository;
import com.wishconnect.domain.scholarship.service.ScholarshipRecommendationService;
import com.wishconnect.domain.user.entity.User;
import com.wishconnect.domain.user.repository.UserRepository;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class NotificationSchedulerTest {

	@Mock
	private ScholarshipRepository scholarshipRepository;
	@Mock
	private UserRepository userRepository;
	@Mock
	private NotificationService notificationService;
	@Mock
	private ScholarshipRecommendationService scholarshipRecommendationService;

	@InjectMocks
	private NotificationScheduler scheduler;

	private final User user = User.createLocal("u@example.com", "user01", "encoded", "김위시", "010-1111-2222");

	@Test
	@DisplayName("지원 가능한 공고를 최대 20건까지 추천 순위대로 알린다")
	void notifiesInRankingOrder() {
		Scholarship first = scholarship(2L);
		Scholarship second = scholarship(1L);
		given(userRepository.findAll()).willReturn(List.of(user));
		given(scholarshipRecommendationService.findTopEligibleIds(user.getId(), 20)).willReturn(List.of(2L, 1L));
		given(scholarshipRepository.findAllById(List.of(2L, 1L))).willReturn(List.of(second, first));

		scheduler.createRecommendationNotifications();

		InOrder order = inOrder(notificationService);
		order.verify(notificationService).createRecommendationNotification(user, first);
		order.verify(notificationService).createRecommendationNotification(user, second);
	}

	@Test
	@DisplayName("지원 가능한 공고가 없거나 온보딩을 끝내지 않은 회원에게는 알리지 않는다")
	void skipsWhenNothingEligible() {
		given(userRepository.findAll()).willReturn(List.of(user));
		given(scholarshipRecommendationService.findTopEligibleIds(any(), anyInt())).willReturn(List.of());

		scheduler.createRecommendationNotifications();

		verify(notificationService, never()).createRecommendationNotification(any(), any());
	}

	private static Scholarship scholarship(long id) {
		Scholarship scholarship = Scholarship.builder().title("장학금" + id).build();
		ReflectionTestUtils.setField(scholarship, "id", id);
		return scholarship;
	}
}
