package com.lumem.hgest.repository;

import com.lumem.hgest.model.user.StoredUser;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StoredUserRepository extends JpaRepository<StoredUser,Long>, JpaSpecificationExecutor<StoredUser> {
    @Query("""
            select u from user_info u
            where lower(u.userName) = lower(:alias) or u.email = lower(:alias)
            order by case when u.userName = :alias then 0 else 1 end, u.id
            limit 1""")
    StoredUser findByAlias(@Param("alias") String alias);
    boolean existsByUserNameIgnoreCase(String userName);
    boolean existsByUserNameIgnoreCaseAndIdNot(String userName, long id);
    boolean existsByEmail(String email);

    boolean existsByIdAndAssignedServicesId(long id, long serviceId);
}